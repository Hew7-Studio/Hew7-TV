package dev.hew7.tv.platform

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import okio.buffer

/**
 * [LocalFiles] in one private folder of the app's own (Android's app storage, or the PC user's
 * %LOCALAPPDATA% folder). Only names the app makes are taken ([LocalFiles.NAME]), so a name can
 * never point outside the folder; a copy is written beside the old one and moved into place, so a
 * failed or oversized copy never leaves half a file.
 */
class FolderFiles(folder: java.nio.file.Path) : LocalFiles {
    private val dir: Path = folder.toOkioPath()
    private val fs = FileSystem.SYSTEM

    private fun fileOf(name: String): Path {
        require(LocalFiles.NAME.matches(name)) { "bad file name" }
        return dir / name
    }

    override fun write(name: String, from: okio.Source, maxBytes: Long): Boolean {
        val target = fileOf(name)
        val partial = dir / "$name.part"
        fs.createDirectories(dir)
        var total = 0L
        val ok = runCatching {
            fs.sink(partial).buffer().use { out ->
                val buffer = okio.Buffer()
                while (true) {
                    val n = from.read(buffer, 64 * 1024)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) return@runCatching false
                    out.write(buffer, n)
                }
            }
            true
        }.getOrDefault(false)
        if (!ok) {
            fs.delete(partial, mustExist = false)
            return false
        }
        fs.atomicMove(partial, target)
        return true
    }

    override fun read(name: String): okio.Source? = fileOf(name).takeIf { fs.exists(it) }?.let { fs.source(it) }

    override fun delete(name: String) = fs.delete(fileOf(name), mustExist = false)
}
