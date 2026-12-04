package com.tnl.snapnote.sync

import com.tnl.snapnote.data.Merge
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.data.NotebookJson
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Một lượt đồng bộ, dùng chung cho Android và Windows.
 * Drive: My Drive/TNL SnapNote/notebook.json + TNL SnapNote/images/<ảnh>.
 */
object SyncEngine {
    const val FOLDER = "TNL SnapNote"
    const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"

    /** Chạy đồng bộ với Drive; trả về khi xong (đã ghi kết quả về máy). Ném DriveException khi lỗi. */
    suspend fun run(token: String, progress: (String) -> Unit) {
        val drive = DriveClient(token)
        val folder = drive.ensureFolder("root", FOLDER)
        val imgFolder = drive.ensureFolder(folder, "images")

        // 1. Gộp sổ tay
        val manifest = drive.findChild(folder, "notebook.json")
        val remote = manifest?.let { NotebookJson.fromJson(String(drive.download(it.id), Charsets.UTF_8)) }
        val local = NoteRepository.snapshot()
        val merged = if (remote != null) Merge.merge(local, remote) else Merge.merge(local, local)

        // 2. Ảnh
        val remoteImgs = drive.list("'$imgFolder' in parents and trashed = false").associateBy { it.name }
        val needed = merged.entries.map { it.imageFile }.toHashSet()
        var up = 0
        var down = 0
        for (name in needed) {
            val f = NoteRepository.imageFile(name)
            val r = remoteImgs[name]
            if (r == null && f.exists()) {
                progress("Đang tải ảnh lên… ${++up}")
                drive.create(imgFolder, name, "image/jpeg", f.readBytes())
            } else if (r != null && !f.exists()) {
                progress("Đang tải ảnh về… ${++down}")
                drive.downloadTo(r.id, f)
            }
        }
        // Ảnh của mục đã xoá → thùng rác Drive (chỉ ảnh cũ hơn 1 ngày, tránh xoá ảnh máy khác vừa tải lên).
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val cutoff = iso.format(Date(System.currentTimeMillis() - 24L * 3600 * 1000))
        for ((name, r) in remoteImgs) {
            if (name !in needed && r.createdTime.isNotEmpty() && r.createdTime < cutoff) runCatching { drive.trash(r.id) }
        }

        // 3. Ghi sổ tay lên Drive
        val json = NotebookJson.toJson(merged).toByteArray(Charsets.UTF_8)
        if (manifest == null) drive.create(folder, "notebook.json", "application/json", json)
        else drive.update(manifest.id, "application/json", json)

        // 4. Ghi về máy
        NoteRepository.applyMerged(merged)
    }
}
