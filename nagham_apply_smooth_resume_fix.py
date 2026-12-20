#!/usr/bin/env python3
# -*- coding: utf-8 -*-
# إصلاح نغم: سلاسة تمرير المكتبة + حفظ موضع كل ملف + زر السابق.
# يشغّل من جذر مستودع NaghamBestHD على الالتزام المحدد أدناه.
from __future__ import annotations

import hashlib
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

EXPECTED_HEAD = "453075a5b6740ffd947467983eeaaa10001e27b0"

FILES = {
    "service": Path("app/src/main/java/com/naghambest/hd/playback/PlaybackService.kt"),
    "vm": Path("app/src/main/java/com/naghambest/hd/NaghamViewModel.kt"),
    "screens": Path("app/src/main/java/com/naghambest/hd/ui/NaghamScreens.kt"),
}


def fail(message: str) -> None:
    print(f"\nفشل آمن: {message}", file=sys.stderr)
    print("لم يُكمل البرنامج أي تعديل إذا كان الفحص الأولي قد فشل.", file=sys.stderr)
    raise SystemExit(2)


def replace_once(source: str, old: str, new: str, label: str) -> str:
    count = source.count(old)
    if count != 1:
        fail(f"{label}: المطلوب تطابق واحد، لكن الموجود {count}. قد تكون النسخة مختلفة.")
    return source.replace(old, new, 1)


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main() -> int:
    root = Path(__file__).resolve().parent
    if not (root / "settings.gradle.kts").is_file():
        fail("ضع هذا الملف في المجلد الرئيسي لمستودع NaghamBestHD حيث يوجد settings.gradle.kts.")

    git = shutil.which("git")
    if not git:
        fail("Git غير مثبت أو غير موجود في PATH.")
    head = subprocess.run(
        [git, "rev-parse", "HEAD"], cwd=root, text=True,
        stdout=subprocess.PIPE, stderr=subprocess.PIPE
    )
    if head.returncode != 0:
        fail("تعذر قراءة رأس المستودع الحالي باستخدام git.")
    actual_head = head.stdout.strip()
    if actual_head != EXPECTED_HEAD:
        fail(
            "نسخة المستودع ليست النسخة التي فُحصت لهذا الإصلاح.\n"
            f"المتوقع: {EXPECTED_HEAD}\n"
            f"الموجود: {actual_head}\n"
            "لا تتابع فوق نسخة مختلفة؛ حدّث المستودع أو اطلب مواءمة الإصلاح مع الالتزام الجديد."
        )

    originals: dict[str, str] = {}
    for key, rel in FILES.items():
        path = root / rel
        if not path.is_file():
            fail(f"الملف المطلوب غير موجود: {rel}")
        originals[key] = path.read_text(encoding="utf-8")

    service = originals["service"]
    vm = originals["vm"]
    screens = originals["screens"]

    # 1) Media3: force Previous to select the preceding MediaItem.
    service = replace_once(
        service,
        ".setSeekForwardIncrementMs(skipMs)\n            .build()",
        ".setSeekForwardIncrementMs(skipMs)\n"
        "            .setMaxSeekToPreviousPositionMs(Long.MAX_VALUE)\n"
        "            .build()",
        "إصلاح أمر السابق"
    )

    # 2) Keep per-file SharedPreferences checkpoints, but stop Room emissions every second.
    service = replace_once(
        service,
        "if (player.isPlaying) saveCurrentPosition()\n            handler.postDelayed(this, 1_000L)",
        "if (player.isPlaying) saveCurrentPosition(writeDatabase = false)\n"
        "            handler.postDelayed(this, 1_000L)",
        "تخفيف الحفظ الدوري"
    )

    old_persistence = '''    private fun persistPosition(mediaId: String, positionMs: Long): Job {
        val safe = positionMs.coerceAtLeast(0L)
        getSharedPreferences(POSITION_PREFS, MODE_PRIVATE).edit()
            .putLong("pos_$mediaId", safe)
            .putString("last_played_uri", mediaId)
            .putString("last_track_uri", mediaId)
            .putLong("last_played_pos_ms", safe)
            .apply()
        return serviceScope.launch {
            runCatching {
                NaghamDatabase.get(this@PlaybackService)
                    .audioDao()
                    .updatePosition(mediaId, safe)
            }
        }
    }

    private fun saveCurrentPosition(): Job? {
        val id = player.currentMediaItem?.mediaId ?: return null
        return persistPosition(id, player.currentPosition)
    }'''
    new_persistence = '''    private fun persistPosition(
        mediaId: String,
        positionMs: Long,
        writeDatabase: Boolean = true
    ): Job? {
        val safe = positionMs.coerceAtLeast(0L)

        // Fast per-file checkpoint. Keep it separate from the Room library Flow
        // so the entire list is not invalidated once per second during scrolling.
        getSharedPreferences(POSITION_PREFS, MODE_PRIVATE).edit()
            .putLong("pos_$mediaId", safe)
            .putString("last_played_uri", mediaId)
            .putString("last_track_uri", mediaId)
            .putLong("last_played_pos_ms", safe)
            .apply()

        if (!writeDatabase) return null

        return serviceScope.launch {
            runCatching {
                NaghamDatabase.get(this@PlaybackService)
                    .audioDao()
                    .updatePosition(mediaId, safe)
            }
        }
    }

    private fun saveCurrentPosition(writeDatabase: Boolean = true): Job? {
        val id = player.currentMediaItem?.mediaId ?: return null
        return persistPosition(id, player.currentPosition, writeDatabase)
    }'''
    service = replace_once(service, old_persistence, new_persistence, "دوال حفظ الموضع")

    # 3) Cache track entities by URI; avoid scanning the entire list on every poll.
    vm = replace_once(
        vm,
        "    private var playbackBuildJob: Job? = null\n"
        "    private var playRequestVersion = 0L",
        "    private var playbackBuildJob: Job? = null\n"
        "    private var tracksByUri: Map<String, AudioTrackEntity> = emptyMap()\n"
        "    private var playRequestVersion = 0L",
        "إضافة فهرس URI"
    )
    vm = replace_once(
        vm,
        '''        viewModelScope.launch {
            tracks.collect { latest ->
                if (_currentTrack.value == null) {
                    val lastUri = lastTrackPrefs.getString("last_track_uri", null)
                    _currentTrack.value = latest.firstOrNull { it.uri == lastUri }
                }
            }
        }''',
        '''        viewModelScope.launch {
            tracks.collect { latest ->
                // Rebuild only when Room actually emits a changed library list.
                tracksByUri = latest.associateBy { it.uri }
                if (_currentTrack.value == null) {
                    val lastUri = lastTrackPrefs.getString("last_track_uri", null)
                    _currentTrack.value = lastUri?.let(tracksByUri::get)
                }
            }
        }''',
        "تحديث فهرس URI"
    )
    vm = replace_once(
        vm,
        "val match = tracks.value.firstOrNull { it.uri == mediaId }",
        "val match = tracksByUri[mediaId]",
        "بحث الملف في مؤقت التشغيل"
    )
    vm = replace_once(
        vm,
        "val track = tracks.value.firstOrNull { it.uri == mediaItem?.mediaId }",
        "val track = mediaItem?.mediaId?.let(tracksByUri::get)",
        "بحث الملف عند الانتقال"
    )
    vm = replace_once(
        vm,
        '''_currentTrack.value = tracks.value.firstOrNull { it.uri == mediaController.currentMediaItem?.mediaId }
                        ?: tracks.value.firstOrNull { it.uri == lastUri }''',
        '''_currentTrack.value = mediaController.currentMediaItem?.mediaId?.let(tracksByUri::get)
                        ?: lastUri?.let(tracksByUri::get)''',
        "استعادة الملف الحالي عند الاتصال"
    )

    # 4) Keep the current LazyColumn design and URI keys; identify the shared row type.
    screens = replace_once(
        screens,
        "itemsIndexed(tracks, key = { _, item -> item.uri }) { _, item ->",
        'itemsIndexed(\n'
        '                            tracks,\n'
        '                            key = { _, item -> item.uri },\n'
        '                            contentType = { _, _ -> "audio_track" }\n'
        '                        ) { _, item ->',
        "تحسين قائمة الملفات"
    )

    patched = {"service": service, "vm": vm, "screens": screens}
    invariants = [
        (".setMaxSeekToPreviousPositionMs(Long.MAX_VALUE)" in service, "عتبة زر السابق"),
        ("saveCurrentPosition(writeDatabase = false)" in service, "إيقاف Room الدوري"),
        ('putLong("pos_$mediaId", safe)' in service, "حفظ موضع مستقل لكل ملف"),
        ("if (!writeDatabase) return null" in service, "الفصل بين SharedPreferences وRoom"),
        ("tracksByUri = latest.associateBy { it.uri }" in vm, "فهرس ملفات URI"),
        ("val match = tracksByUri[mediaId]" in vm, "عدم مسح المكتبة في polling"),
        ("mediaItem?.mediaId?.let(tracksByUri::get)" in vm, "مطابقة انتقالات الملفات"),
        ('contentType = { _, _ -> "audio_track" }' in screens, "نوع عناصر LazyColumn"),
        ("key = { _, item -> item.uri }" in screens, "مفتاح URI ثابت"),
    ]
    failed = [label for passed, label in invariants if not passed]
    if failed:
        fail("فشل التحقق النهائي: " + "، ".join(failed))

    # All replacements and checks are complete before the first write.
    backup_dir = Path(tempfile.mkdtemp(prefix="nagham-fix-backup-"))
    for key, rel in FILES.items():
        shutil.copy2(root / rel, backup_dir / (key + ".original"))

    try:
        for key, rel in FILES.items():
            target = root / rel
            temp = target.with_suffix(target.suffix + ".tmp")
            temp.write_text(patched[key], encoding="utf-8", newline="\n")
            os.replace(temp, target)

        diff_check = subprocess.run(
            [git, "diff", "--check"], cwd=root, text=True,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT
        )
        if diff_check.returncode != 0:
            raise RuntimeError("git diff --check failed:\n" + diff_check.stdout)
    except Exception:
        for key, rel in FILES.items():
            backup = backup_dir / (key + ".original")
            if backup.exists():
                shutil.copy2(backup, root / rel)
        raise

    print("\nتم تطبيق التعديلات على 3 ملفات فقط:")
    for rel in FILES.values():
        print(f"  OK  {rel}")
    print("\nلم يتغير ملف DAO أو إعدادات النوم أو تصميم الشاشة أو ألوانها.")
    print(f"نسخ الأمان محفوظة خارج المستودع هنا: {backup_dir}")

    wrapper = root / "gradlew"
    if not wrapper.is_file():
        print("\nلم أجد gradlew؛ تم تطبيق التعديلات وفحص git diff --check فقط.")
        return 0

    print("\nبدء بناء APK Debug...")
    build = subprocess.run(
        ["bash", str(wrapper), "--no-daemon", ":app:assembleDebug"],
        cwd=root
    )
    apk = root / "app/build/outputs/apk/debug/app-debug.apk"
    if build.returncode == 0 and apk.is_file() and apk.stat().st_size > 0:
        print("\nنجح بناء APK:")
        print(apk)
        print("SHA-256:", sha256(apk))
        return 0

    print("\nتم تطبيق الإصلاح، لكن بناء APK لم يكتمل على هذه البيئة.")
    print("راجع رسالة Gradle أعلاه؛ قد تكون بيئة Java أو Android SDK أو تنزيل الاعتماديات غير متاحة.")
    return build.returncode or 3


if __name__ == "__main__":
    raise SystemExit(main())
