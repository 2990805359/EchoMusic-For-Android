package com.hoowhoami.echomusic.mobile

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.*
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException

/** Switch between authorized copies of the same encoded file without replaying bytes. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class PlaybackSource(
    private val upstream: DataSource,
    private val links: (Uri) -> List<String>,
) : DataSource by upstream {
    private var candidates = emptyList<String>().iterator()
    private lateinit var initial: DataSpec
    private var delivered = 0L
    private var expected = C.LENGTH_UNSET.toLong()

    override fun open(dataSpec: DataSpec): Long {
        candidates = emptyList<String>().iterator()
        delivered = 0L
        expected = C.LENGTH_UNSET.toLong()
        if (dataSpec.uri.scheme != "echo") return upstream.open(dataSpec)
        initial = dataSpec
        candidates = links(dataSpec.uri).iterator()
        if (!candidates.hasNext()) throw MusicError("没有可用的音频地址")
        return openNext().also { expected = it }
    }

    private fun canSwitch(error: IOException): Boolean =
        candidates.hasNext() &&
            !Thread.currentThread().isInterrupted &&
            (error !is InterruptedIOException || error is SocketTimeoutException)

    private fun openNext(): Long {
        while (true) {
            val next = Uri.parse(candidates.next())
            try {
                val size = upstream.open(initial.subrange(delivered).withUri(next))
                if (size == 0L || (size > 0 && expected > 0 && delivered + size != expected))
                    throw MusicError("备用音频长度不匹配")
                return size
            } catch (e: IOException) {
                if (!canSwitch(e)) throw e
                upstream.close()
            }
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        while (true) {
            try {
                val n = upstream.read(buffer, offset, length)
                if (n > 0) delivered += n
                if (n == C.RESULT_END_OF_INPUT && delivered < expected) throw java.io.EOFException()
                return n
            } catch (e: IOException) {
                if (!canSwitch(e)) throw e
                upstream.close()
                openNext()
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun explainPlayback(error: PlaybackException, local: Boolean): String {
    val chain = generateSequence<Throwable>(error) { it.cause }.take(12).toList()
    chain.filterIsInstance<MusicError>().firstOrNull()?.message?.let {
        return it
    }
    if (local) return "本地音频读取失败（${error.errorCode}），请检查文件权限或编码"
    val http = chain.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
    val detail =
        when {
            http != null -> "音频服务器返回 HTTP ${http.responseCode}"
            chain.any { it is HttpDataSource.InvalidContentTypeException } -> "音频服务器返回的内容不是音频"
            error.errorCode in 3000..4999 -> "无法解析或解码音频，可切换标准音质"
            error.errorCode in 2000..2999 -> "读取音频 · " + networkIssue(chain.last())
            else -> "播放器异常"
        }
    return "$detail（${error.errorCode}）"
}
