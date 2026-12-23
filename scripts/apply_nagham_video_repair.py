#!/usr/bin/env python3
"""Safely applies the Nagham video diagnostics and music-navigation repair."""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

ROOT = Path.cwd()


def replace_once(source: str, old: str, new: str, label: str) -> str:
    """Apply one exact replacement, or accept an already-applied replacement."""
    old_count = source.count(old)
    new_count = source.count(new)
    # Some replacements intentionally retain the old block inside the new
    # block (for example, they append a new NavigationBarItem after the last
    # existing item). Prefer the exact new block marker when it is present.
    if new_count == 1:
        return source
    if old_count == 1 and new_count == 0:
        return source.replace(old, new, 1)
    raise RuntimeError(
        f"SAFE STOP [{label}]: expected one original block and no patched block, "
        f"or one already-patched block; found original={old_count}, patched={new_count}. "
        "No source files were written. Check that the repository is based on Nagham build #52."
    )


def validate(source: str, marker: str, label: str) -> None:
    count = source.count(marker)
    if count != 1:
        raise RuntimeError(f"VALIDATION FAILED [{label}]: expected marker once, found {count}.")


def read_text(root: Path, rel: str) -> str:
    path = root / rel
    if not path.is_file():
        raise RuntimeError(f"Required project file is missing: {rel}")
    return path.read_text(encoding="utf-8")


def build_changes(root: Path) -> dict[Path, str]:
    app_rel = Path("app/src/main/java/com/naghambest/hd/NaghamApplication.kt")
    video_ui_rel = Path("app/src/main/java/com/nagham/videoplayer/ui/VideoApp.kt")
    main_ui_rel = Path("app/src/main/java/com/naghambest/hd/ui/NaghamScreens.kt")
    build_gradle_rel = Path("app/build.gradle.kts")
    manifest_rel = Path("app/src/main/AndroidManifest.xml")

    # The current manifest uses NaghamApplication, not VideoApplication.
    manifest = read_text(root, str(manifest_rel))
    if 'android:name=".NaghamApplication"' not in manifest:
        raise RuntimeError("SAFE STOP: AndroidManifest.xml does not point to .NaghamApplication.")
    gradle = read_text(root, str(build_gradle_rel))
    for required in (
        'implementation("androidx.media3:media3-exoplayer:$media3")',
        'implementation("androidx.media3:media3-ui:$media3")',
        'implementation("androidx.media3:media3-session:$media3")',
    ):
        if required not in gradle:
            raise RuntimeError(f"SAFE STOP: required existing Media3 component is missing: {required}")

    app = read_text(root, str(app_rel))
    video_ui = read_text(root, str(video_ui_rel))
    main_ui = read_text(root, str(main_ui_rel))

    app_old = """    override fun onCreate() {
        super.onCreate()
        CrashHandler.init(this)
    }
"""
    app_new = """    override fun onCreate() {
        super.onCreate()
        // Install both handlers on the Application class actually declared in AndroidManifest.xml.
        // CrashLogger records fatal video/UI exceptions, then delegates to CrashHandler.
        CrashHandler.init(this)
        com.nagham.videoplayer.CrashLogger.install(this)
        com.nagham.diagnostics.AppDiagnosticsRecorder.startMainThreadJankMonitor(this)
    }
"""
    app = replace_once(app, app_old, app_new, "Application diagnostics installation")
    validate(app, "com.nagham.videoplayer.CrashLogger.install(this)", "CrashLogger is active")
    validate(app, "AppDiagnosticsRecorder.startMainThreadJankMonitor(this)", "jank monitor is active")

    nav_old = """                    NavigationBarItem(
                        selected = page == "trash", onClick = { page = "trash"; selectedFolderKey = null },
                        icon = { Icon(Icons.Default.DeleteSweep, null) }, label = { Text("السلة", fontSize = 9.sp) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = Accent, selectedTextColor = Accent, indicatorColor = CardRaised)
                    )
"""
    nav_new = """                    NavigationBarItem(
                        selected = page == "trash", onClick = { page = "trash"; selectedFolderKey = null },
                        icon = { Icon(Icons.Default.DeleteSweep, null) }, label = { Text("السلة", fontSize = 9.sp) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = Accent, selectedTextColor = Accent, indicatorColor = CardRaised)
                    )
                    NavigationBarItem(
                        selected = false,
                        onClick = {
                            val host = context.findActivity()
                            val musicIntent = Intent(
                                context,
                                com.naghambest.hd.MainActivity::class.java
                            ).addFlags(
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            )
                            if (host != null) {
                                host.startActivity(musicIntent)
                                host.finish()
                            } else {
                                musicIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(musicIntent)
                            }
                        },
                        icon = { Icon(Icons.Default.MusicNote, null) },
                        label = { Text("الموسيقى", fontSize = 9.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Accent,
                            selectedTextColor = Accent,
                            indicatorColor = CardRaised
                        )
                    )
"""
    video_ui = replace_once(video_ui, nav_old, nav_new, "Music destination in video navigation")
    validate(video_ui, 'label = { Text("الموسيقى", fontSize = 9.sp) }', "Music navigation item")

    header_old = """                Text("${errorLogs.size} تقرير مسجل", color = TextMuted, fontSize = 10.sp)
            }
            if (errorLogs.isNotEmpty()) {
"""
    header_new = """                Text("${errorLogs.size} تقرير مسجل", color = TextMuted, fontSize = 10.sp)
            }
            IconButton(onClick = { errorLogs = getStoredErrorLogs(context) }) {
                Icon(Icons.Default.Refresh, "تحديث السجل", tint = Champagne)
            }
            if (errorLogs.isNotEmpty()) {
"""
    main_ui = replace_once(main_ui, header_old, header_new, "Main error screen refresh")

    empty_old = '                Text("النظام يعمل بثبات ممتاز ولله الحمد", color = TextMuted, fontSize = 11.sp)\n'
    empty_new = '                Text("ستظهر هنا الأعطال التي يرصدها التطبيق ومشغل الفيديو.", color = TextMuted, fontSize = 11.sp)\n'
    main_ui = replace_once(main_ui, empty_old, empty_new, "Honest empty error state")

    logs_old = """private fun getStoredErrorLogs(context: android.content.Context): List<String> {
    val prefs = context.getSharedPreferences("nagham_errors", android.content.Context.MODE_PRIVATE)
    val set = prefs.getStringSet("logs", emptySet()) ?: emptySet()
    return set.toList().sorted().reversed()
}
"""
    logs_new = """private fun getStoredErrorLogs(context: android.content.Context): List<String> {
    val allLogs = mutableListOf<String>()

    // Keep legacy entries created by older app builds.
    val legacyPrefs = context.getSharedPreferences("nagham_errors", android.content.Context.MODE_PRIVATE)
    val legacySet = legacyPrefs.getStringSet("logs", emptySet()) ?: emptySet()
    allLogs.addAll(legacySet)

    // Read the crash store actually written by CrashHandler.
    allLogs.addAll(CrashHandler.getLogs(context))

    // Video playback errors are written by Media3/CrashLogger to app-private storage.
    val videoLog = runCatching {
        com.nagham.videoplayer.CrashLogger.read(context)
    }.getOrDefault("")
    if (videoLog.isNotBlank() && videoLog != "تعذر قراءة سجل الأخطاء") {
        allLogs.add("سجل مشغل الفيديو:\\n$videoLog")
    }

    // Include main-thread stalls and diagnostics collected by AppDiagnosticsRecorder.
    val diagnostics = runCatching {
        com.nagham.diagnostics.AppDiagnosticsRecorder.readLogs(context)
    }.getOrDefault("")
    if (diagnostics.isNotBlank()) {
        allLogs.add("سجل تشخيص أداء التطبيق:\\n$diagnostics")
    }

    return allLogs.filter { it.isNotBlank() }.distinct().asReversed()
}
"""
    main_ui = replace_once(main_ui, logs_old, logs_new, "Unified error-log reader")
    validate(main_ui, "com.nagham.videoplayer.CrashLogger.read(context)", "video log source exposed")
    validate(main_ui, "CrashHandler.getLogs(context)", "fatal crash source exposed")
    validate(main_ui, "com.nagham.diagnostics.AppDiagnosticsRecorder.readLogs(context)", "diagnostics source exposed")

    return {
        root / app_rel: app,
        root / video_ui_rel: video_ui,
        root / main_ui_rel: main_ui,
    }


def apply(root: Path, write: bool) -> None:
    changes = build_changes(root)
    if not write:
        print("CHECK OK: all three source files match the expected build #52 structure.")
        print("CHECK OK: Media3 ExoPlayer, UI and session dependencies already exist.")
        print("CHECK OK: diagnostics bridge and music navigation are ready to apply or already applied.")
        return

    pending = [(path, value) for path, value in changes.items() if not path.read_text(encoding="utf-8") == value]
    if not pending:
        print("NO CHANGE: repair is already applied; files were not rewritten.")
        return

    # All source blocks are validated above before the first write.
    temp_files: list[tuple[Path, Path]] = []
    try:
        for path, value in pending:
            temp = path.with_name(path.name + ".nagham-repair-tmp")
            temp.write_text(value, encoding="utf-8", newline="\n")
            temp_files.append((temp, path))
        for temp, target in temp_files:
            temp.replace(target)
            print("PATCHED:", target.relative_to(root))
    except Exception:
        for temp, _ in temp_files:
            try:
                temp.unlink(missing_ok=True)
            except Exception:
                pass
        raise


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--check", action="store_true", help="validate the project and already-applied repair without writing")
    mode.add_argument("--apply", action="store_true", help="apply the repair (default)")
    args = parser.parse_args()
    try:
        apply(ROOT, write=not args.check)
        return 0
    except Exception as exc:
        print(str(exc), file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
