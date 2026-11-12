package energy.ftw.shared

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Small files the app leaves for its other parts (the push check, the
 * widgets), by name. On iPhone they sit in the App Group directory
 * (`AppGroupFiles` in Cache.swift), where the notification extension, a
 * separate process, reads what the app wrote. On Android the app gives a
 * directory of its own, usually [DirectoryFiles] over `filesDir`; tests
 * give a temporary one.
 */
public interface SharedFiles {
    /** A file's name and when it last changed, in milliseconds since 1970. */
    public class Stored(public val name: String, public val modifiedMs: Long)

    /** The file's bytes, or null when there is none or it cannot be read. */
    public fun read(name: String): ByteArray?

    /** Replaces the file as one step, so a reader never sees half of it. */
    @Throws(IOException::class)
    public fun write(name: String, bytes: ByteArray)

    /** Removes the file if there is one. */
    public fun remove(name: String)

    /** Every file there is. */
    public fun list(): List<Stored>
}

/**
 * [SharedFiles] in one directory, made on the first write. A write goes to
 * a temporary file beside the target and is then renamed over it.
 */
public class DirectoryFiles(public val directory: File) : SharedFiles {
    override fun read(name: String): ByteArray? = try {
        File(directory, name).takeIf { it.isFile }?.readBytes()
    } catch (_: IOException) {
        null
    }

    override fun write(name: String, bytes: ByteArray) {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("cannot make $directory")
        val temp = File.createTempFile(".$name-", ".tmp", directory)
        try {
            temp.writeBytes(bytes)
            Files.move(temp.toPath(), File(directory, name).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    override fun remove(name: String) {
        File(directory, name).delete()
    }

    override fun list(): List<SharedFiles.Stored> =
        directory.listFiles { f -> f.isFile && !f.name.startsWith(".") }.orEmpty().map { SharedFiles.Stored(it.name, it.lastModified()) }
}
