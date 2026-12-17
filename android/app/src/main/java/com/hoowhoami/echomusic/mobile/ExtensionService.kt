package com.hoowhoami.echomusic.mobile

import android.app.Service
import android.content.Intent
import android.os.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/** Dedicated isolated UID. Only receives bounded, public track metadata and extension state. */
class ExtensionService : Service() {
    private val worker = HandlerThread("EchoExtensions")
    private val main = Handler(Looper.getMainLooper())
    private val engines = mutableMapOf<String, ExtensionVm>()
    private val bridge by lazy {
        assets.open("extension.mjs").bufferedReader().use { it.readText() }
    }
    private lateinit var channel: Messenger

    override fun onCreate() {
        super.onCreate()
        worker.start()
        channel =
            Messenger(
                Handler(worker.looper) { message ->
                    val reply = message.replyTo
                    val args = message.data
                    val id = args.getString("id").orEmpty()
                    val event = args.getString("event").orEmpty()
                    // A non-yielding third-party script cannot stall the player or the UI.
                    val expired = Runnable {
                        android.os.Process.killProcess(android.os.Process.myPid())
                    }
                    main.postDelayed(expired, 4500L)
                    val result =
                        runCatching {
                                runBlocking {
                                        if (event == "activate") {
                                            engines.remove(id)?.close()
                                            val vm = ExtensionVm()
                                            engines[id] = vm
                                            vm.install(args.getString("code").orEmpty(), bridge)
                                        }
                                        engines
                                            .getValue(id)
                                            .dispatch(JSONObject(args.getString("input")!!))
                                            .toString()
                                    }
                                    .also { require(it.length <= 24000) }
                            }
                            .getOrNull()
                    if (result == null || event == "deactivate")
                        runCatching { engines.remove(id)?.close() }
                    main.removeCallbacks(expired)
                    val response =
                        Message.obtain().apply {
                            arg1 = message.arg1
                            data =
                                Bundle().apply {
                                    putString("id", id)
                                    putString("event", event)
                                    putString("output", result)
                                }
                        }
                    runCatching { reply.send(response) }
                    true
                }
            )
    }

    override fun onBind(intent: Intent): IBinder = channel.binder

    override fun onDestroy() {
        Handler(worker.looper).post {
            engines.values.forEach { it.close() }
            engines.clear()
        }
        worker.quitSafely()
        super.onDestroy()
    }
}
