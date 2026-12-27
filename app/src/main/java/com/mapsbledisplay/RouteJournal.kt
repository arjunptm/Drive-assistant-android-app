package com.mapsbledisplay

import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One directory per deliberate start. A missing closing record means interrupted.
 * Only the writer thread opens these files. Never resume capture from disk. */
internal class RouteJournal private constructor(val dir: File) {
    val route = dir.name.substringBefore('-')
    private val log = File(dir, "events.jsonl")
    private val finish = File(dir, "finish")
    private val graphics = mutableSetOf<String>()
    var bytes = 0L
        private set
    var events = 0
        private set
    var posts = 0
        private set
    var duration = 0L
        private set
    var dropped = 0
        private set
    var status = "interrupted"
        private set
    val icons get() = graphics.size

    companion object {
        const val budget = 480L * 1024 * 1024
        private const val reserve = 128L * 1024 * 1024
        private val fileName = Regex("""[a-f0-9]{64}\.png""")
        private val directory = Regex("""(01A|01B|custom)-[a-f0-9-]{36}""")
        fun start(root: File, route: String): RouteJournal {
            require(route in setOf("01A", "01B", "custom"))
            val dir = File(root, route+"-"+UUID.randomUUID())
            check(dir.mkdirs())
            check(dir.usableSpace > reserve)
            return RouteJournal(dir)
        }

        fun list(root: File) = root.listFiles().orEmpty()
            .filter { it.isDirectory && directory.matches(it.name) }
            .sortedByDescending { it.lastModified() }.map { RouteJournal(it).apply { restore() } }
    }

    // A process can die after a nested closing brace. LF is the commit marker.
    private fun eachRow(read: (String) -> Unit) {
        if (!log.exists() || log.length() == 0L) return
        val terminated = RandomAccessFile(log,"r").use { f ->
            f.seek(f.length() - 1)
            f.read() == 10
        }
        log.useLines { lines ->
            val iterator = lines.iterator()
            while (iterator.hasNext()) {
                val line = iterator.next()
                if (!terminated && !iterator.hasNext()) break
                read(line)
            }
        }
    }

    private fun restore() {
        for (f in dir.listFiles().orEmpty()) if (fileName.matches(f.name)) {
            graphics.add(f.nameWithoutExtension)
            bytes += f.length()
        }
        bytes += log.length()
        val summary = if (finish.isFile && finish.length() < 256)
            finish.readText().split(' ') else emptyList()
        if (summary.size == 6 && summary[0] in listOf("completed", "limited", "interrupted") &&
            summary.drop(1).all { it.toLongOrNull() != null } && summary[5].toLong() == bytes) {
            status = summary[0]
            events = summary[1].toInt()
            posts = summary[2].toInt()
            duration = summary[3].toLong()
            dropped = summary[4].toInt()
            return
        }
        // Crash recovery. Count complete rows only. Preserve the original partial file locally.
        val time = Regex(""""ms":(\d+)""")
        eachRow { line ->
            events++
            if ("\"type\":\"post\"" in line) posts++
            time.find(line)?.groupValues?.get(1)?.toLongOrNull()?.let { duration = it }
        }
    }

    private fun room(n: Int) {
        check(bytes + n <= budget && dir.usableSpace > reserve + n)
    }

    fun save(id: String, png: ByteArray) {
        require(fileName.matches("$id.png") && png.size in 1..5*1024*1024)
        if (id in graphics) return
        room(png.size)
        val tmp = File(dir, "graphic.tmp")
        tmp.writeBytes(png)
        check(tmp.renameTo(File(dir, "$id.png")))
        graphics.add(id)
        bytes += png.size
    }

    fun append(line: String, ms: Long, post: Boolean) {
        check(!finish.exists() && ms >= duration && '\n' !in line && line.endsWith('}'))
        val data = (line + "\n").toByteArray()
        room(data.size)
        log.appendBytes(data)
        bytes += data.size
        events++
        if (post) posts++
        duration = ms
    }

    fun close(state: String, losses: Int) {
        require(state in setOf("completed","interrupted","limited"))
        status = state
        dropped = losses
        val tmp = File(dir, "finish.tmp")
        tmp.writeText("$state $events $posts $duration $losses $bytes")
        check(tmp.renameTo(finish))
    }

    fun manifest() = """{"version":2,"route":"$route","status":"$status","durationMs":$duration,"dropped":$dropped,"events":$events,"graphics":$icons,"posts":$posts}"""

    fun export(output: OutputStream) {
        ZipOutputStream(output.buffered()).use { zip ->
            fun entry(name: String, write: () -> Unit) {
                zip.putNextEntry(ZipEntry(name).apply { time = 0L })
                write()
                zip.closeEntry()
            }
            entry("manifest.json") { zip.write(manifest().toByteArray()) }
            entry("events.jsonl") {
                eachRow { line ->
                    zip.write(line.toByteArray())
                    zip.write(10)
                }
            }
            zip.setLevel(0)
            for (id in graphics.sorted()) entry("icons/$id.png") {
                File(dir, "$id.png").inputStream().use { it.copyTo(zip) }
            }
        }
    }

    fun delete() {
        require(directory.matches(dir.name))
        for (file in checkNotNull(dir.listFiles())) check(file.isFile && file.delete())
        check(dir.delete())
    }
}
