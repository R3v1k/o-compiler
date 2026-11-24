package o

import jasmin.ClassFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

/** A complete standalone JVM output directory, including readable Jasmin and the O runtime. */
data class CompilationOutput(val directory: Path, val classNames: List<String>)

/** Assemble the complete program before publishing any artifacts. */
class ProgramCompiler {
    fun compile(program: Program, outputDirectory: Path, sourceName: String = "program.o"): CompilationOutput {
        val assembly = CodeGenerator().generate(program, sourceName)
        val artifacts = linkedMapOf<String, ByteArray>()
        for ((internalName, source) in assembly) {
            val classFile = ClassFile()
            try {
                ByteArrayInputStream(source.toByteArray(UTF_8)).use {
                    classFile.readJasmin(it, "$internalName.j", false)
                }
                if (classFile.errorCount() != 0) {
                    throw IOException("Jasmin reported ${classFile.errorCount()} errors for $internalName")
                }
                artifacts["$internalName.j"] = source.toByteArray(UTF_8)
                artifacts["$internalName.class"] = ByteArrayOutputStream().use {
                    classFile.write(it)
                    it.toByteArray()
                }
            } catch (failure: Exception) {
                throw IOException("Cannot assemble $internalName: ${failure.message}", failure)
            }
        }
        for (name in RUNTIME_CLASSES) {
            val resource = "o/runtime/$name.class"
            val bytes = javaClass.classLoader.getResourceAsStream(resource)?.use { it.readBytes() }
                ?: throw IOException("Missing bundled runtime class $resource; rebuild the compiler")
            artifacts[resource] = bytes
        }
        val directory = outputDirectory.toAbsolutePath().normalize()
        publish(directory, artifacts)
        return CompilationOutput(directory, assembly.keys.map { it.replace('/', '.') })
    }

    /** Keep unrelated files and refuse to overwrite manually changed generated output. */
    private fun publish(directory: Path, artifacts: Map<String, ByteArray>) {
        Files.createDirectories(directory)
        val manifestPath = safePath(directory, MANIFEST)
        val previous = if (Files.exists(manifestPath, NOFOLLOW_LINKS)) {
            Files.readAllLines(manifestPath, UTF_8).associate { line ->
                val fields = line.split(' ', limit = 2)
                if (fields.size != 2 || !fields[0].matches(Regex("[a-f0-9]{64}"))) {
                    throw IOException("Invalid generated-file manifest: $manifestPath")
                }
                safePath(directory, fields[1])
                fields[1] to fields[0]
            }
        } else emptyMap()
        // Validate every collision before writing anything, including stale generated files.
        for (name in artifacts.keys + previous.keys) {
            val path = safePath(directory, name)
            if (Files.exists(path, NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw IOException("Output is not a regular file: $path")
                val current = digest(Files.readAllBytes(path))
                val next = artifacts[name]?.let(::digest)
                if (current != next && current != previous[name]) {
                    throw IOException("Refusing to overwrite changed or unrelated file: $path; choose another --out directory")
                }
            }
        }
        for ((name, bytes) in artifacts) {
            val path = safePath(directory, name)
            Files.createDirectories(path.parent)
            atomicWrite(path, bytes)
        }
        for (name in previous.keys - artifacts.keys) Files.deleteIfExists(safePath(directory, name))
        val manifest = artifacts.entries.joinToString("\n", postfix = "\n") { (name, bytes) -> "${digest(bytes)} $name" }
        atomicWrite(manifestPath, manifest.toByteArray(UTF_8))
    }

    private fun safePath(directory: Path, name: String): Path {
        val relative = Path.of(name)
        if (relative.isAbsolute || relative.any { it.toString() == ".." } || name.isEmpty()) {
            throw IOException("Invalid generated artifact path: $name")
        }
        val resolved = directory.resolve(relative).normalize()
        if (resolved == directory || !resolved.startsWith(directory)) throw IOException("Invalid artifact path: $name")
        var current = directory
        for (part in relative) {
            current = current.resolve(part)
            if (Files.isSymbolicLink(current)) throw IOException("Refusing to write through output symlink: $current")
        }
        return resolved
    }

    private fun atomicWrite(path: Path, bytes: ByteArray) {
        val temporary = Files.createTempFile(path.parent, ".o-write-", ".tmp")
        try {
            Files.write(temporary, bytes)
            try {
                Files.move(temporary, path, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temporary, path, REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

    private companion object {
        const val MANIFEST = ".o-compiler-manifest"
        val RUNTIME_CLASSES = listOf("OClass", "OAnyValue", "OAnyRef", "OInteger", "OReal", "OBoolean",
            "OArray", "OList", "OInit", "ORuntimeException", "Runner")
    }
}
