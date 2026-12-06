package com.norypt.ashes.engine.testing

import com.norypt.ashes.engine.fs.BlockFile
import com.norypt.ashes.engine.fs.FileSystemPort
import com.norypt.ashes.engine.fs.NoSpaceException
import com.norypt.ashes.engine.fs.SpaceInfo
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Random

/** Thrown by every operation once the filesystem is frozen: the process is "dead". */
class SimulatedProcessDeath : Error("simulated process death")

/**
 * A block-based in-memory filesystem with real ENOSPC semantics.
 *
 * Data lives in a fixed byte array carved into blocks. Files own blocks; deleting a file frees
 * its blocks but leaves their bytes in place, exactly like a real disk, so a test can stain the
 * free blocks with a marker and check that a wipe removed every trace. Newly allocated blocks
 * are zero-filled, as the kernel does for partial block writes. Blocks are handed out in a
 * shuffled order so files fragment realistically.
 *
 * `freeze()` makes every further operation throw [SimulatedProcessDeath], which is how tests
 * model the process being killed at an arbitrary point: nothing after that reaches the "disk".
 */
class InMemoryFileSystem(
    capacityBytes: Long,
    val blockSize: Int = 4096,
    private val maxEntriesPerDir: Int = Int.MAX_VALUE,
    seed: Long = 1,
    /** Like F2FS: with no free block left, not even an empty file or directory can be created. */
    private val entriesNeedSpace: Boolean = false,
) : FileSystemPort {

    sealed class Node {
        class Dir(val entries: LinkedHashMap<String, Node> = LinkedHashMap()) : Node()
        class File(val blocks: ArrayList<Int> = ArrayList(), var length: Long = 0) : Node()
        class Link(val target: String) : Node()
    }

    val disk: ByteArray = ByteArray(capacityBytes.toInt())
    private val blockCount = (capacityBytes / blockSize).toInt()
    private val free = ArrayDeque<Int>()
    private val root = Node.Dir()

    @Volatile
    private var frozen = false

    /** Called before every mutating operation with its name and path. Tests inject faults here. */
    var opHook: ((op: String, path: Path) -> Unit)? = null

    init {
        require(capacityBytes % blockSize == 0L)
        (0 until blockCount).shuffled(Random(seed)).forEach(free::addLast)
    }

    // ── test helpers ─────────────────────────────────────────────────────────────────────────

    fun freeze() {
        frozen = true
    }

    fun unfreeze() {
        frozen = false
    }

    val freeBlocks: Int get() = free.size
    val freeBytes: Long get() = free.size.toLong() * blockSize

    fun freeBlockIds(): Set<Int> = free.toSet()

    /** Writes [marker] into every byte of every free block: "deleted data" waiting to be recovered. */
    fun stainFreeBlocks(marker: Byte) {
        for (b in free) java.util.Arrays.fill(disk, b * blockSize, (b + 1) * blockSize, marker)
    }

    fun blockBytes(block: Int): ByteArray = disk.copyOfRange(block * blockSize, (block + 1) * blockSize)

    fun countBlocksContaining(marker: Byte): Int =
        (0 until blockCount).count { b -> (b * blockSize until (b + 1) * blockSize).any { disk[it] == marker } }

    /** path string → content for every regular file. */
    fun snapshot(): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        fun walk(dir: Node.Dir, prefix: String) {
            for ((name, node) in dir.entries) {
                val p = "$prefix/$name"
                when (node) {
                    is Node.Dir -> walk(node, p)
                    is Node.File -> out[p] = readAll(node)
                    is Node.Link -> out[p] = ("-> " + node.target).toByteArray()
                }
            }
        }
        walk(root, "")
        return out
    }

    fun putFile(path: Path, content: ByteArray) {
        create(path).use { it.pwrite(0, ByteBuffer.wrap(content)) }
    }

    fun symlink(link: Path, target: Path) {
        val (parent, name) = parentAndName(link)
        parent.entries[name] = Node.Link(joinSegs(segs(target)))
    }

    /** Test-only: moves a directory entry (the shredder's rename step). */
    fun rename(from: Path, to: Path) {
        mutate("rename", from)
        val (fromParent, fromName) = parentAndName(from)
        val node = fromParent.entries[fromName] ?: throw IOException("no such file: $from")
        val (toParent, toName) = parentAndName(to)
        if (toParent.entries.containsKey(toName)) throw IOException("exists: $to")
        fromParent.entries.remove(fromName)
        toParent.entries[toName] = node
    }

    /** Test-only: block ids currently owned by a file. */
    fun blocksOf(path: Path): List<Int> =
        (resolve(segs(path), follow = true) as? Node.File)?.blocks?.toList() ?: throw IOException("not a file: $path")

    fun mkdirs(dir: Path) {
        var d = root
        for (s in segs(dir)) {
            d = when (val n = d.entries[s]) {
                null -> Node.Dir().also { d.entries[s] = it }
                is Node.Dir -> n
                else -> throw IOException("not a directory: $s")
            }
        }
    }

    // ── FileSystemPort ───────────────────────────────────────────────────────────────────────

    override fun space(dir: Path): SpaceInfo = SpaceInfo(freeBytes, blockSize.toLong())

    override fun exists(path: Path): Boolean = resolve(segs(path), follow = true) != null

    override fun isDirectory(path: Path): Boolean = resolve(segs(path), follow = true) is Node.Dir

    override fun realPath(path: Path): Path {
        val resolved = resolveSegs(segs(path)) ?: throw IOException("no such file: $path")
        return toPath(resolved)
    }

    override fun size(path: Path): Long =
        (resolve(segs(path), follow = true) as? Node.File)?.length ?: throw IOException("not a file: $path")

    override fun mkdir(dir: Path) {
        mutate("mkdir", dir)
        val (parent, name) = parentAndName(dir)
        if (parent.entries.containsKey(name)) throw IOException("exists: $dir")
        if (parent.entries.size >= maxEntriesPerDir) throw NoSpaceException("directory full")
        if (entriesNeedSpace && free.isEmpty()) throw NoSpaceException()
        parent.entries[name] = Node.Dir()
    }

    override fun list(dir: Path): List<Path> {
        val d = resolve(segs(dir), follow = true) as? Node.Dir ?: throw IOException("not a directory: $dir")
        val base = segs(dir)
        return d.entries.keys.map { toPath(base + it) }
    }

    override fun create(path: Path): BlockFile {
        mutate("create", path)
        val (parent, name) = parentAndName(path)
        if (parent.entries.containsKey(name)) throw IOException("exists: $path")
        if (parent.entries.size >= maxEntriesPerDir) throw NoSpaceException("directory full")
        if (entriesNeedSpace && free.isEmpty()) throw NoSpaceException()
        val node = Node.File()
        parent.entries[name] = node
        return MemFile(node, path)
    }

    override fun open(path: Path): BlockFile {
        val node = resolve(segs(path), follow = true) as? Node.File ?: throw IOException("not a file: $path")
        return MemFile(node, path)
    }

    override fun delete(path: Path) {
        mutate("delete", path)
        val (parent, name) = parentAndName(path)
        val node = parent.entries[name] ?: throw IOException("no such file: $path")
        if (node is Node.Dir) throw IOException("is a directory: $path")
        parent.entries.remove(name)
        if (node is Node.File) {
            node.blocks.forEach(free::addLast) // data stays on "disk"
            node.blocks.clear()
        }
    }

    override fun removeDir(dir: Path) {
        mutate("rmdir", dir)
        val (parent, name) = parentAndName(dir)
        val node = parent.entries[name] as? Node.Dir ?: throw IOException("not a directory: $dir")
        if (node.entries.isNotEmpty()) throw IOException("directory not empty: $dir")
        parent.entries.remove(name)
    }

    override fun fsyncDir(dir: Path) {
        mutate("fsyncDir", dir)
    }

    // ── internals ────────────────────────────────────────────────────────────────────────────

    private fun mutate(op: String, path: Path) {
        if (frozen) throw SimulatedProcessDeath()
        opHook?.invoke(op, path)
    }

    private fun segs(p: Path): List<String> {
        val n = p.normalize()
        return (0 until n.nameCount).map { n.getName(it).toString() }
    }

    private fun joinSegs(s: List<String>) = "/" + s.joinToString("/")

    private fun toPath(s: List<String>): Path = Paths.get(joinSegs(s))

    private fun parentAndName(path: Path): Pair<Node.Dir, String> {
        val s = segs(path)
        if (s.isEmpty()) throw IOException("root")
        val parentSegs = resolveSegs(s.dropLast(1)) ?: throw IOException("no such directory: ${path.parent}")
        val parent = resolve(parentSegs, follow = false) as? Node.Dir ?: throw IOException("not a directory: ${path.parent}")
        return parent to s.last()
    }

    /** Canonical segments with symlinks resolved, or null if something is missing. */
    private fun resolveSegs(s: List<String>, depth: Int = 0): List<String>? {
        if (depth > 8) return null
        var node: Node = root
        val out = ArrayList<String>()
        for ((i, name) in s.withIndex()) {
            val dir = node as? Node.Dir ?: return null
            val child = dir.entries[name] ?: return null
            if (child is Node.Link) {
                val targetSegs = segs(Paths.get(child.target)) + s.drop(i + 1)
                return resolveSegs(targetSegs, depth + 1)
            }
            out += name
            node = child
        }
        return out
    }

    private fun resolve(s: List<String>, follow: Boolean): Node? {
        val canonical = if (follow) resolveSegs(s) ?: return null else s
        var node: Node = root
        for (name in canonical) {
            node = (node as? Node.Dir)?.entries?.get(name) ?: return null
        }
        return node
    }

    private fun readAll(f: Node.File): ByteArray {
        val out = ByteArray(f.length.toInt())
        for (i in out.indices) out[i] = disk[f.blocks[i / blockSize] * blockSize + i % blockSize]
        return out
    }

    private inner class MemFile(private val node: Node.File, private val path: Path) : BlockFile {
        private var closed = false

        override val length: Long get() = node.length

        override fun pwrite(offset: Long, buf: ByteBuffer): Int {
            mutate("pwrite", path)
            check(!closed)
            val n = buf.remaining()
            if (n == 0) return 0
            val needed = ceilDiv(offset + n, blockSize.toLong()).toInt()
            while (node.blocks.size < needed && free.isNotEmpty()) {
                val b = free.removeFirst()
                java.util.Arrays.fill(disk, b * blockSize, (b + 1) * blockSize, 0)
                node.blocks += b
            }
            val capacity = node.blocks.size.toLong() * blockSize
            val writable = minOf(n.toLong(), capacity - offset).toInt()
            if (writable <= 0) throw NoSpaceException()
            for (i in 0 until writable) {
                val pos = offset + i
                disk[node.blocks[(pos / blockSize).toInt()] * blockSize + (pos % blockSize).toInt()] = buf.get()
            }
            node.length = maxOf(node.length, offset + writable)
            return writable
        }

        override fun pread(offset: Long, buf: ByteBuffer): Int {
            check(!closed)
            if (offset >= node.length) return 0
            val n = minOf(buf.remaining().toLong(), node.length - offset).toInt()
            for (i in 0 until n) {
                val pos = offset + i
                buf.put(disk[node.blocks[(pos / blockSize).toInt()] * blockSize + (pos % blockSize).toInt()])
            }
            return n
        }

        override fun fsync() = mutate("fsync", path)

        override fun dropCache() {}

        override fun preallocate(length: Long): Boolean {
            if (length > node.length) truncate(length)
            return true
        }

        override fun truncate(length: Long) {
            mutate("truncate", path)
            val needed = ceilDiv(length, blockSize.toLong()).toInt()
            while (node.blocks.size > needed) free.addLast(node.blocks.removeAt(node.blocks.size - 1))
            while (node.blocks.size < needed) {
                if (free.isEmpty()) throw NoSpaceException()
                val b = free.removeFirst()
                java.util.Arrays.fill(disk, b * blockSize, (b + 1) * blockSize, 0)
                node.blocks += b
            }
            node.length = length
        }

        override fun close() {
            closed = true
        }
    }

    private fun ceilDiv(a: Long, b: Long): Long = (a + b - 1) / b
}
