package us.crafties.hyoshi

import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import androidx.core.view.updatePadding
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.tabs.TabLayout
import dev.oneuiproject.oneui.layout.ToolbarLayout
import dev.oneuiproject.oneui.widget.BottomTabLayout
import dev.oneuiproject.oneui.widget.CardItemView
import dev.oneuiproject.oneui.widget.Separator
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private enum class Tab { FILES, CHART, TOOLS }

    private data class Row(
        val title: String,
        val summary: String? = null,
        val highlight: Boolean = false,
        val onClick: () -> Unit,
    )

    private data class Section(val tab: Tab, val title: String, val rows: List<Row>)

    private val backend by lazy { Backend(applicationContext) }
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getPreferences(MODE_PRIVATE) }
    private lateinit var list: LinearLayout
    private lateinit var scroll: View
    private lateinit var toolbar: ToolbarLayout
    private lateinit var tabs: BottomTabLayout
    private lateinit var searchFab: FloatingActionButton
    private var project = JSONObject()
    private var busy = true
    private var activeTab = Tab.FILES
    private var query = ""
    private var onPick: ((Uri) -> Unit)? = null

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { onPick?.invoke(it) }
    }
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let {
            backend.grantTree(it, folder)
            prefs.edit().putString("folder", it.toString()).apply()
            render()
        }
    }
    private val folder get() = prefs.getString("folder", "")!!

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        toolbar = findViewById(R.id.toolbar)
        scroll = findViewById(R.id.scroll)
        list = findViewById(R.id.list)
        tabs = findViewById(R.id.bottom_tabs)
        searchFab = findViewById(R.id.search_fab)

        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                activeTab = Tab.entries[tab.position]
                applyFilters()
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        tabs.getTabAt(0)?.select()
        searchFab.setOnClickListener {
            toolbar.startSearchMode(object : ToolbarLayout.SearchModeListener {
                override fun onSearchModeToggle(view: SearchView, isActive: Boolean) {
                    if (!isActive) {
                        query = ""
                        applyFilters()
                    }
                }
                override fun onQueryTextSubmit(text: String?): Boolean = true
                override fun onQueryTextChange(text: String?): Boolean {
                    query = text.orEmpty()
                    applyFilters()
                    return true
                }
            })
        }
        toolbar.addOnBottomOcclusionChangedListener(this) { occlusion, _, _ ->
            val dp = resources.displayMetrics.density
            val params = searchFab.layoutParams as ViewGroup.MarginLayoutParams
            params.bottomMargin = occlusion + (8 * dp).toInt()
            searchFab.layoutParams = params
            scroll.updatePadding(bottom = occlusion + (16 * dp).toInt())
        }

        work("Starting…") {
            if (!Python.isStarted()) Python.start(AndroidPlatform(applicationContext))
            backend.init()
            // The draft survives the activity being recreated or killed.
            val saved = prefs.getString("draft", null)
            val fresh = if (saved != null) JSONObject(saved) else backend.call("new_project") as JSONObject
            runOnUiThread { project = fresh }
        }
    }

    override fun onStop() {
        super.onStop()
        if (project.length() > 0) prefs.edit().putString("draft", project.toString()).apply()
    }

    /** Run [block] off the main thread, one job at a time; redraw when it ends. */
    private fun work(label: String, block: () -> Unit) {
        busy = true
        toolbar.setTitle("Hyoshi", label)
        worker.execute {
            val failure = runCatching(block).exceptionOrNull()
            runOnUiThread {
                busy = false
                toolbar.setTitle("Hyoshi", "Hyoshi")
                render()
                failure?.let { show("Something went wrong", it.message ?: it.toString()) }
            }
        }
    }

    private fun show(title: String, text: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(text)
            .setPositiveButton(android.R.string.ok, null).show()
    }

    private fun ask(title: String, value: String, number: Boolean = false, done: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(value)
            if (number) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
        }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ -> done(input.text.toString().trim()) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun fileRow(label: String, target: JSONObject, key: String, mime: String): Row {
        val name = target.optString(key).let { if (it.isEmpty()) "Not selected" else File(it).name }
        return Row(label, name) {
            onPick = { uri -> work("Copying…") {
                val path = backend.copyIn(uri, key + if (target.has("difficulty")) "_chart" else "")
                runOnUiThread { target.put(key, path) }
            } }
            picker.launch(arrayOf(mime))
        }
    }

    private fun textRow(key: String, number: Boolean = false) = Row(
        key.replaceFirstChar { it.uppercase() },
        project.optString(key).ifEmpty { "Empty" },
    ) {
        ask(key.replaceFirstChar { it.uppercase() }, project.optString(key), number) {
            project.put(key, it)
            render()
        }
    }

    private fun sections(): List<Section> {
        if (project.length() == 0) return emptyList()
        val chart = project.getJSONArray("charts").getJSONObject(0)
        val levels = arrayOf("easy", "normal", "hard", "expert", "master", "append")
        return listOf(
            Section(Tab.FILES, "Files", listOf(
                fileRow("Jacket", project, "jacket", "image/*"),
                fileRow("Audio track", project, "track", "*/*"),
                fileRow("Preview audio", project, "track_pre", "*/*"),
            )),
            Section(Tab.FILES, "Metadata", listOf(
                textRow("title"), textRow("charter"), textRow("lyricist"), textRow("composer"),
                textRow("arranger"), textRow("artist"), textRow("vocals"), textRow("collab"),
                textRow("offset_ms", true),
            )),
            // One chart is editable here; extra difficulties from an imported zip are kept as they are.
            Section(Tab.CHART, "Chart", listOf(
                fileRow("Chart file", chart, "path", "*/*"),
                Row("Difficulty", chart.getString("difficulty")) {
                    AlertDialog.Builder(this).setTitle("Difficulty")
                        .setItems(levels) { _, i -> chart.put("difficulty", levels[i]); render() }.show()
                },
                Row("Level", chart.optString("level")) {
                    ask("Level", chart.optString("level"), true) { chart.put("level", it); render() }
                },
            )),
            Section(Tab.TOOLS, "Import", listOf(
                Row("Project .zip") {
                    onPick = { uri -> work("Importing…") {
                        load(backend.call("import_zip", backend.copyIn(uri, "import_zip")) as JSONObject)
                    } }
                    picker.launch(arrayOf("*/*"))
                },
                Row("UntitledCharts link") { link("untitledcharts") },
                Row("Chart Cyanvas link") { link("ccarchive") },
            )),
            Section(Tab.TOOLS, "Output", listOf(
                Row("Save to", describeOutputFolder(folder)) { folderPicker.launch(null) },
                Row("Compile .chart.gs6") { export("compile_chart") },
                Row("Export project .zip") { export("build_zip") },
                Row("New project") {
                    AlertDialog.Builder(this).setTitle("Discard this project?")
                        .setPositiveButton("Discard") { _, _ ->
                            work("Resetting…") { load(backend.call("new_project") as JSONObject) }
                        }
                        .setNegativeButton(android.R.string.cancel, null).show()
                },
            )),
        )
    }

    private fun render() {
        list.removeAllViews()
        if (project.length() == 0) return

        for (section in sections()) {
            val header = Separator(this).apply { text = section.title; tag = section }
            val card = layoutInflater.inflate(R.layout.view_card, list, false) as LinearLayout
            card.tag = section
            section.rows.forEachIndexed { i, spec ->
                card.addView(CardItemView(this).apply {
                    title = spec.title
                    summary = spec.summary
                    isSummaryUserUpdatable = spec.highlight
                    fullWidthDivider = true
                    showTopDivider = i > 0
                    setOnClickListener { if (!busy) spec.onClick() }
                })
            }
            list.addView(header)
            list.addView(card)
        }
        toolbar.expandedSubtitle = project.optString("title").ifEmpty { "Chart builder" }
        applyFilters()
    }

    private fun matches(row: Row, q: String) =
        row.title.contains(q, true) || row.summary?.contains(q, true) == true

    private fun applyFilters() {
        val q = query.trim()
        for (i in 0 until list.childCount) {
            val view = list.getChildAt(i)
            val section = view.tag as? Section ?: continue
            if (view is Separator) {
                view.visibility = if ((q.isEmpty() && section.tab == activeTab) ||
                    (q.isNotEmpty() && section.rows.any { matches(it, q) })) View.VISIBLE else View.GONE
            } else if (view is LinearLayout) {
                var first = true
                for (j in 0 until view.childCount) {
                    val row = view.getChildAt(j) as CardItemView
                    val visible = if (q.isEmpty()) section.tab == activeTab
                    else matches(section.rows[j], q)
                    row.visibility = if (visible) View.VISIBLE else View.GONE
                    row.showTopDivider = visible && !first
                    if (visible) first = false
                }
                view.visibility = if (first) View.GONE else View.VISIBLE
            }
        }
    }

    private fun load(next: JSONObject) {
        next.remove("_notes")
        runOnUiThread { project = next }
    }

    private fun link(site: String) = ask("Level link", "") { url ->
        work("Importing…") { load(backend.call("import_level", site, url) as JSONObject) }
    }

    private fun export(method: String) {
        val snapshot = JSONObject(project.toString())
        val target = folder
        work("Working…") {
            val started = System.currentTimeMillis() - 2000
            val result = backend.call(method, snapshot) as JSONObject
            val errors = result.getJSONArray("errors")
            val message = if (errors.length() > 0) {
                (0 until errors.length()).joinToString("\n") { errors.getString(it) }
            } else {
                File(filesDir, "out").walk()
                    .filter { it.isFile && it.lastModified() >= started }
                    .joinToString("\n") { backend.saveOutput(it, target) }
            }
            runOnUiThread { show(if (errors.length() > 0) "Fix these first" else "Saved", message) }
        }
    }
}
