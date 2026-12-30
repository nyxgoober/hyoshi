package us.crafties.hyoshi

import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import dev.oneuiproject.oneui.layout.ToolbarLayout
import dev.oneuiproject.oneui.widget.CardItemView
import dev.oneuiproject.oneui.widget.Separator
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private val backend by lazy { Backend(applicationContext) }
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getPreferences(MODE_PRIVATE) }
    private lateinit var list: LinearLayout
    private lateinit var toolbar: ToolbarLayout
    private var project = JSONObject()
    private var busy = true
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
        list = findViewById(R.id.list)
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

    private fun header(text: String) {
        list.addView(Separator(this).apply { this.text = text })
    }

    private fun row(title: String, summary: String? = null, onClick: () -> Unit) {
        list.addView(CardItemView(this).apply {
            this.title = title
            this.summary = summary
            showTopDivider = list.getChildAt(list.childCount - 1) is CardItemView
            setOnClickListener { if (!busy) onClick() }
        })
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

    private fun file(label: String, target: JSONObject, key: String, mime: String) {
        val name = target.optString(key).let { if (it.isEmpty()) "Not selected" else File(it).name }
        row(label, name) {
            onPick = { uri -> work("Copying…") {
                val path = backend.copyIn(uri, key + if (target.has("difficulty")) "_chart" else "")
                runOnUiThread { target.put(key, path) }
            } }
            picker.launch(arrayOf(mime))
        }
    }

    private fun text(label: String, key: String, number: Boolean = false) =
        row(label, project.optString(key).ifEmpty { "Empty" }) {
            ask(label, project.optString(key), number) { project.put(key, it); render() }
        }

    private fun render() {
        list.removeAllViews()
        if (project.length() == 0) return

        header("Files")
        file("Jacket", project, "jacket", "image/*")
        file("Audio track", project, "track", "*/*")
        file("Preview audio", project, "track_pre", "*/*")

        header("Chart")
        // One chart is editable here; extra difficulties from an imported zip are kept as they are.
        val chart = project.getJSONArray("charts").getJSONObject(0)
        file("Chart file", chart, "path", "*/*")
        val levels = arrayOf("easy", "normal", "hard", "expert", "master", "append")
        row("Difficulty", chart.getString("difficulty")) {
            AlertDialog.Builder(this).setTitle("Difficulty")
                .setItems(levels) { _, i -> chart.put("difficulty", levels[i]); render() }.show()
        }
        row("Level", chart.optString("level")) {
            ask("Level", chart.optString("level"), true) { chart.put("level", it); render() }
        }

        header("Metadata")
        for (key in listOf("title", "charter", "lyricist", "composer", "arranger", "artist", "vocals", "collab"))
            text(key.replaceFirstChar { it.uppercase() }, key)
        text("Offset (ms)", "offset_ms", true)

        header("Import")
        row("Project .zip") {
            onPick = { uri -> work("Importing…") {
                load(backend.call("import_zip", backend.copyIn(uri, "import_zip")) as JSONObject)
            } }
            picker.launch(arrayOf("*/*"))
        }
        row("UntitledCharts link") { link("untitledcharts") }
        row("Chart Cyanvas link") { link("ccarchive") }

        header("Output")
        row("Save to", describeOutputFolder(folder)) { folderPicker.launch(null) }
        row("Compile .chart.gs6") { export("compile_chart") }
        row("Export project .zip") { export("build_zip") }
        row("New project") {
            AlertDialog.Builder(this).setTitle("Discard this project?")
                .setPositiveButton("Discard") { _, _ ->
                    work("Resetting…") { load(backend.call("new_project") as JSONObject) }
                }
                .setNegativeButton(android.R.string.cancel, null).show()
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
