package com.hoowhoami.echomusic.mobile

import com.dokar.quickjs.QuickJs
import java.io.Closeable
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject

data class Extension(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val code: String,
) {
    fun json() =
        obj(
            "id" to id,
            "name" to name,
            "description" to description,
            "version" to version,
            "code" to code,
        )

    companion object {
        fun parse(j: JSONObject, code: String = j.text("code")): Extension {
            val id = j.text("id")
            require(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}").matches(id))
            require(j.text("name").isNotBlank() && j.text("version").isNotBlank())
            require(code.isNotBlank() && code.toByteArray().size <= 128 * 1024)
            return Extension(
                id,
                j.text("name").take(55),
                j.text("version").take(24),
                j.text("description").take(200),
                code,
            )
        }

        fun readZip(input: InputStream): Extension {
            val files = mutableMapOf<String, ByteArray>()
            ZipInputStream(input).use { zip ->
                var total = 0
                var count = 0
                val bytes = ByteArray(8192)
                while (true) {
                    val e = zip.nextEntry ?: break
                    require(
                        ++count <= 80 &&
                            !e.name.startsWith('/') &&
                            !e.name.contains('\\') &&
                            ".." !in e.name.split('/')
                    )
                    if (e.isDirectory) continue
                    val out = java.io.ByteArrayOutputStream()
                    while (true) {
                        val n = zip.read(bytes)
                        if (n < 0) break
                        total += n
                        require(total <= 1024 * 1024)
                        out.write(bytes, 0, n)
                    }
                    require(files.put(e.name, out.toByteArray()) == null)
                }
            }
            val manifest = files.keys.single { it.substringAfterLast('/') == "manifest.json" }
            val j = JSONObject(String(files.getValue(manifest)))
            val main = j.text("main").removePrefix("./")
            require(main.endsWith(".js") || main.endsWith(".mjs"))
            val path = manifest.removeSuffix("manifest.json") + main
            return parse(j, String(files.getValue(path)))
        }
    }
}

// Called only in the isolated Android service or by JVM tests.
class ExtensionVm : Closeable {
    private val engine =
        QuickJs.create(Dispatchers.Default).apply {
            memoryLimit = 12L * 1024 * 1024
            maxStackSize = 384L * 1024
        }

    suspend fun install(script: String, bridge: String) {
        engine.addModule("echo-plugin.js", script)
        engine.evaluate<Any?>(bridge, "host.mjs", true)
    }

    suspend fun dispatch(input: JSONObject): JSONObject {
        val output =
            engine.evaluate<String>(
                "await globalThis.dispatchEcho(" + input.toString().wire() + ")"
            )
        return JSONObject(output)
    }

    override fun close() = engine.close()
}
