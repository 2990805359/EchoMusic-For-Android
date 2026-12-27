package com.hoowhoami.echomusic.mobile

import android.content.*
import android.os.*
import androidx.compose.runtime.*
import org.json.JSONObject

const val VINYL = "echomusic-vinyl-rotation"
const val STATIC = "theme-static"
const val ORDER = "playback-control-order"
const val SPECTRUM = "spectrum-visualizer"
const val COVER_COLOR = "cover-color-lyric"
val adapters = setOf(VINYL, STATIC, ORDER, SPECTRUM, COVER_COLOR)

data class ToolAction(val owner: String, val kind: String, val id: String, val label: String)

class ExtensionHost(private val p: PlaybackService) : ServiceConnection {
    private val prefs = p.getSharedPreferences("extensions", Context.MODE_PRIVATE)
    val acceleratorPackage by lazy {
        p.assets.open("github-accelerator.zip").use { Extension.readZip(it) }
    }
    val mirrors = MirrorSettings(prefs)
    val mirror: Mirror?
        get() = if (github.configured) github.current
            else if (active(ACCELERATOR) && ACCELERATOR in running) mirrors.current else null

    val github = MirrorSettings(p.getSharedPreferences("githubSources", Context.MODE_PRIVATE))

    var safe by mutableStateOf(prefs.getBoolean("safe", false))
        private set

    var enabled by mutableStateOf(prefs.getStringSet("enabled", emptySet()).orEmpty().toSet())
        private set

    var installed by mutableStateOf(prefs.getStringSet("installed", emptySet()).orEmpty().toSet())
        private set

    var coverStyle by mutableStateOf(
        prefs.getString("coverStyle", null)
            ?: if (prefs.getBoolean("vinyl", VINYL in enabled)) "vinyl" else "default"
    )
        private set
    val vinyl get() = coverStyle == "vinyl"

    init {
        if (VINYL in installed) {
            installed = installed - VINYL
            enabled = enabled - VINYL
            prefs.edit().putBoolean("vinyl", vinyl).putStringSet("installed", installed)
                .putStringSet("enabled", enabled).apply()
        }
    }

    fun chooseCover(style: String) {
        require(style in setOf("default", "vinyl", "full", "record"))
        if (style == "default" && coverStyle != "default")
            prefs.edit().putString("previousCoverStyle", coverStyle).apply()
        coverStyle = style
        prefs.edit().putString("coverStyle", style).putBoolean("vinyl", vinyl).apply()
    }

    fun enableCover(enabled: Boolean) {
        chooseCover(if (enabled) prefs.getString("previousCoverStyle", null) ?: "full" else "default")
    }

    var theme by mutableIntStateOf(prefs.getInt("theme", 0))
        private set

    var reverse by mutableStateOf(prefs.getBoolean("reverse", true))
        private set

    var period by mutableIntStateOf(prefs.getInt("period", 24))
        private set

    var actions by mutableStateOf<List<ToolAction>>(emptyList())
        private set

    var problems by mutableStateOf<Set<String>>(emptySet())
        private set

    var running by mutableStateOf<Set<String>>(emptySet())
        private set

    private var connected = false
    private var channel: Messenger? = null
    private val generation = mutableMapOf<String, Int>()
    private var lastTick = 0L
    private val reply =
        Messenger(
            Handler(Looper.getMainLooper()) { msg ->
                val id = msg.data.getString("id").orEmpty()
                if (active(id) && generation[id] == msg.arg1) {
                    val event = msg.data.getString("event").orEmpty()
                    runCatching { receive(id, event, JSONObject(msg.data.getString("output")!!)) }
                        .onFailure {
                            problems = problems + id
                            switch(id, false)
                            p.message = "插件运行失败，已停用。请检查是否依赖桌面接口。"
                        }
                }
                true
            }
        )

    fun active(id: String) = !safe && id in enabled && id in installed

    fun read(id: String) =
        prefs.getString("package:$id", null)?.let { Extension.parse(JSONObject(it)) }

    fun settings(swatch: Int = theme, seconds: Int = period, swap: Boolean = reverse) {
        theme = swatch
        period = seconds.coerceIn(8, 60)
        reverse = swap
        prefs
            .edit()
            .putInt("theme", theme)
            .putInt("period", period)
            .putBoolean("reverse", reverse)
            .apply()
    }

    fun install(id: String, pkg: Extension? = null) {
        if (id == ACCELERATOR) require(pkg?.code == acceleratorPackage.code)
        require(id !in installed && installed.size < 20)
        require(id in adapters && pkg == null || id !in adapters && pkg?.id == id)
        installed = installed + id
        prefs
            .edit()
            .putStringSet("installed", installed)
            .putString("package:$id", pkg?.json()?.toString())
            .apply()
        if (pkg == null) switch(id, true)
    }

    fun uninstall(id: String) {
        if (id == ACCELERATOR) mirrors.reset()
        switch(id, false)
        installed = installed - id
        problems = problems - id
        prefs
            .edit()
            .putStringSet("installed", installed)
            .remove("package:$id")
            .remove("storage:$id")
            .apply()
    }

    fun safety(value: Boolean) {
        safe = value
        prefs.edit().putBoolean("safe", value).apply()
        stop()
        if (!value) start()
    }

    private fun scripts() = if (safe) emptySet() else (enabled intersect installed) - adapters

    fun start() {
        if (connected || scripts().isEmpty()) return
        connected =
            runCatching {
                    p.bindService(
                        Intent(p, ExtensionService::class.java),
                        this,
                        Context.BIND_AUTO_CREATE,
                    )
                }
                .getOrDefault(false)
        if (!connected) problems = problems + scripts()
    }

    fun switch(id: String, value: Boolean) {
        if (value && (id !in installed || safe)) return
        if (id == ACCELERATOR && !value) mirrors.open = false
        if (!value && id in running) send(id, "deactivate")
        enabled = if (value) enabled + id else enabled - id
        prefs.edit().putStringSet("enabled", enabled).apply()
        generation[id] = (generation[id] ?: 0) + 1
        running = running - id
        actions = actions.filterNot { it.owner == id }
        if (value && id !in adapters) {
            problems = problems - id
            if (channel != null) send(id, "activate") else start()
        }
        if (scripts().isEmpty()) stop()
    }

    fun stop() {
        if (connected) runCatching { p.unbindService(this) }
        mirrors.open = false
        connected = false
        channel = null
        generation.keys.toList().forEach { generation[it] = generation.getValue(it) + 1 }
        actions = emptyList()
        running = emptySet()
    }

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        if (!connected) return
        channel = Messenger(service)
        scripts().forEach { send(it, "activate") }
    }

    override fun onServiceDisconnected(name: ComponentName) {
        problems = problems + scripts()
        safety(true)
        p.message = "插件进程已停止，已开启安全模式"
    }

    override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)

    private fun metadata(s: Song?) =
        s?.let {
            obj(
                "id" to it.id.hashCode().toString(),
                "title" to it.title.take(160),
                "artist" to it.artist.take(160),
                "album" to it.album.take(160),
            )
        }

    fun notifyPlayback(event: String) {
        if (running.isEmpty()) return
        if (event == "timeupdate") {
            val now = SystemClock.elapsedRealtime()
            if (now - lastTick < 1000) return
            lastTick = now
        }
        running.forEach { send(it, event) }
    }

    fun invoke(action: ToolAction, song: Song? = null) {
        if (action in actions && active(action.owner)) send(action.owner, "action", action.id, song)
    }

    private fun send(id: String, event: String, action: String = "", song: Song? = null) {
        val transport = channel ?: return
        val data =
            obj(
                "id" to id,
                "event" to event,
                "action" to action,
                "song" to metadata(song),
                "state" to
                    obj(
                        "position" to p.position,
                        "duration" to p.duration,
                        "playing" to p.playing,
                        "loading" to p.waiting,
                        "track" to metadata(p.current),
                    ),
            )
        val bundle =
            Bundle().apply {
                putString("id", id)
                putString("event", event)
                if (event == "activate") {
                    data.put("storage", JSONObject(prefs.getString("storage:$id", "{}")!!))
                    putString("code", read(id)?.code ?: return)
                }
                putString("input", data.toString())
            }
        val message =
            Message.obtain().also {
                it.arg1 = generation.getOrPut(id) { 1 }
                it.replyTo = reply
                it.data = bundle
            }
        runCatching { transport.send(message) }
            .onFailure {
                safety(true)
                p.message = "插件通信中断，已开启安全模式"
            }
    }

    private fun receive(id: String, event: String, out: JSONObject) {
        val list =
            out.getJSONArray("actions").objects().take(32).map {
                ToolAction(id, it.text("kind"), it.text("id").take(180), it.text("label").take(48))
            }
        if (event == "activate" && list.isEmpty()) throw IllegalArgumentException()
        if (actions.filter { it.owner == id } != list)
            actions = actions.filterNot { it.owner == id } + list
        running = running + id
        val storage = out.child("storage").toString()
        require(storage.length <= 12000)
        if (prefs.getString("storage:$id", "{}") != storage)
            prefs.edit().putString("storage:$id", storage).apply()
        // Only an explicit tap can drive playback or display a plugin message.
        if (event != "action") return
        out.optJSONArray("result").objects().take(1).forEach { op ->
            when (op.text("type")) {
                "githubMirrors" -> if (id == ACCELERATOR && read(id)?.code == acceleratorPackage.code) {
                    mirrors.show(mirrorList(op.optJSONArray("value")))
                }
                "githubDirect" -> if (id == ACCELERATOR) {
                    mirrors.choose(null)
                    p.message = "已恢复 GitHub 直连"
                }
                "message" -> p.message = "${read(id)?.name} · " + op.text("value").take(128)
                "seek" -> if (p.duration > 0) p.seek(op.optLong("value").coerceIn(0, p.duration))
                "toggle" -> p.toggle()
                "play" -> p.resume()
                "pause" -> if (p.requested) p.toggle()
                "next" -> p.step(true)
                "previous" -> p.step(false)
            }
        }
    }
}
