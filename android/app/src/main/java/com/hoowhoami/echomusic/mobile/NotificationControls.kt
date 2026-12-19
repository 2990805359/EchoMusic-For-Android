package com.hoowhoami.echomusic.mobile

import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class NotificationControls(private val service: PlaybackService) : MediaSession.Callback {
    private val like = SessionCommand("echo.like", Bundle.EMPTY)
    private val lyrics = SessionCommand("echo.lyrics", Bundle.EMPTY)

    fun state() = Pair(
        service.current?.let { service.pages().liked(it) } == true,
        service.desktop.style.enabled,
    )

    fun buttons(): List<CommandButton> {
        val (liked, enabled) = state()
        return listOf(
            CommandButton.Builder(if (liked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                .setSessionCommand(like)
                .setDisplayName(if (liked) "取消喜欢" else "我喜欢")
                .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
                .build(),
            CommandButton.Builder(CommandButton.ICON_UNDEFINED)
                .setCustomIconResId(if (enabled) R.drawable.lyrics_on else R.drawable.lyrics_off)
                .setSessionCommand(lyrics)
                .setDisplayName(if (enabled) "关闭桌面歌词" else "开启桌面歌词")
                .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
                .build(),
        )
    }

    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
        if (!session.isMediaNotificationController(controller)) return super.onConnect(session, controller)
        val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
            .add(like).add(lyrics).build()
        return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(commands).build()
    }

    private fun show(message: String) = Toast.makeText(service, message, Toast.LENGTH_SHORT).show()

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ) = Futures.immediateFuture(SessionResult(perform(customCommand)))

    internal fun perform(command: SessionCommand): Int {
        when (command) {
            like -> {
                val song = service.current ?: return SessionResult.RESULT_ERROR_INVALID_STATE
                service.pages().toggleLike(service, song, { show("请先在 EchoMusic 登录酷狗") }, ::show)
            }
            lyrics -> {
                val desktop = service.desktop
                if (!desktop.style.enabled && !Settings.canDrawOverlays(service)) {
                    show("请先在 EchoMusic 的歌词设置中授权桌面歌词")
                    return SessionResult.RESULT_ERROR_PERMISSION_DENIED
                }
                desktop.configure(desktop.style.copy(enabled = !desktop.style.enabled))
            }
            else -> return SessionResult.RESULT_ERROR_NOT_SUPPORTED
        }
        return SessionResult.RESULT_SUCCESS
    }
}
