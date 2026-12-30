# Hyoshi for Samsung (One UI)

Native Kotlin app using [oneui-design](https://github.com/tribalfs/oneui-design) over the same
Python core as the Flutter app. File handling comes from the pre-Flutter Kotlin app (`94103e6~1`).

Not here yet: music videos, alternate vocals, editing extra difficulties, chart conversion.

## Build

CI: run the `samsung` workflow. Add a repo secret `GH_PACKAGES_TOKEN`
(classic token, `read:packages` only).

Locally (JDK 25, Python 3.13, Gradle 9.9): run `./sync.sh` and
`python core/tools/patch_upstream.py` in the repo root, put the `wheels-*` artifacts in
`samsung/wheels/`, run `patch_unitypy.patch("samsung/wheels")` from
`flutter/android_overlay`, export `GH_USERNAME` and `GH_ACCESS_TOKEN`, then
`cd samsung && gradle assembleDebug`.
