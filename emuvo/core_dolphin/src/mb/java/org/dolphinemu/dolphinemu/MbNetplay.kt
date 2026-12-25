// Copyright 2026 Emuvo authors
// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import org.dolphinemu.dolphinemu.features.netplay.NetplayManager
import org.dolphinemu.dolphinemu.features.netplay.NetplaySession
import org.dolphinemu.dolphinemu.features.settings.model.IntSetting
import org.dolphinemu.dolphinemu.features.settings.model.NativeConfig
import org.dolphinemu.dolphinemu.features.settings.model.StringSetting
import org.dolphinemu.dolphinemu.services.GameFileCacheManager

/**
 * «Вдвоём по сети» on GameCube / Wii (mode 5, owner 2026-11-29): Dolphin's own netplay (both
 * phones run the game, frame by frame with the same inputs), driven by Emuvo's game screen
 * instead of Dolphin's lobby screens. One phone hosts on its Wi-Fi / hotspot (direct connection,
 * no traversal server), the others join with the same game file (up to four phones); once all are in — four, or a
 * while after the last one came — the host starts and every game screen boots the game again in netplay (Dolphin's
 * EmulationFragment boots with the session's boot data). GameCube port N / Wii Remote N = the Nth phone in (Dolphin's
 * default mapping by join order).
 */
object MbNetplay {
    private const val TAG = "MBTEST"
    const val PORT = 2626
    const val SERVICE_TYPE = "_emuvo-dolphin._tcp."

    /** What the game screen hears, on the main thread. */
    interface Listener {
        /** players in the session now (1 = waiting for the other phone) */
        fun onPlayers(count: Int, names: String)

        /** both are in: the game screen boots the game again for netplay */
        fun onLaunch(path: String)

        /** could not host / join, or the other phone left */
        fun onEnded(reason: String)
    }

    private var scope: CoroutineScope? = null
    private var listener: Listener? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    @JvmStatic
    val active: Boolean
        get() = NetplayManager.activeSession?.isClosed == false

    @JvmStatic
    val hosting: Boolean
        get() = NetplayManager.activeSession?.isHosting == true

    /** the game boots under netplay (set until the game screen took the boot data) */
    @JvmStatic
    val launching: Boolean
        get() = NetplayManager.activeSession?.isLaunching == true

    @JvmStatic
    fun setListener(l: Listener?) {
        listener = l
    }

    private fun settings(nick: String, address: String?, port: Int) {
        val layer = NativeConfig.LAYER_CURRENT
        try {
            StringSetting.NETPLAY_TRAVERSAL_CHOICE.setString(layer, "direct")
            StringSetting.NETPLAY_NICKNAME.setString(layer, nick.take(30).ifEmpty { "Emuvo" })
            IntSetting.NETPLAY_HOST_PORT.setInt(layer, PORT)
            IntSetting.NETPLAY_CONNECT_PORT.setInt(layer, port)
            if (address != null) StringSetting.NETPLAY_ADDRESS.setString(layer, address)
        } catch (e: RuntimeException) {
            Log.w(TAG, "netplay settings", e)
        }
    }

    /** This phone hosts {@code gamePath}; the guest is waited for, then the game starts. */
    @JvmStatic
    fun host(gamePath: String, nick: String) = start(gamePath, nick, null, PORT)

    /** Joins the phone at {@code address} with the same game. */
    @JvmStatic
    fun join(gamePath: String, nick: String, address: String, port: Int) = start(gamePath, nick, address, port)

    private fun start(gamePath: String, nick: String, address: String?, port: Int) {
        close()
        playerCount = 0
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = s
        s.launch {
            settings(nick, address, port)
            val game = try {
                GameFileCacheManager.addOrGet(gamePath)
            } catch (e: Exception) {
                Log.w(TAG, "netplay: game file", e)
                null
            }
            if (game == null) {
                ended("no game")
                return@launch
            }
            val session = NetplayManager.createSession(arrayOf(game))
            watch(session, s)
            val ok = if (address == null) session.host() else session.join()
            Log.d(TAG, "netplay: " + (if (address == null) "host" else "join $address:$port") + " -> $ok")
            if (!ok) {
                ended(if (address == null) "host failed" else "join failed")
                return@launch
            }
            if (address == null) {
                session.changeGame(game)
                // (owner, 2026-12-13: as little delay as possible) the phones are on one Wi-Fi: a pad buffer of 2 frames
                // instead of Dolphin's 5 (made for the internet)
                try {
                    session.adjustServerPadBufferSize(PAD_BUFFER)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "netplay buffer", e)
                }
                waitAndStart(session)
            }
        }
    }

    private fun watch(session: NetplaySession, s: CoroutineScope) {
        session.players.onEach { players ->
            lastPlayers = players
            playerCount = players.size
            val names = players.joinToString(", ") { it.name }
            Log.d(TAG, "netplay: players ${players.size} ($names)")
            main.post { listener?.onPlayers(players.size, names) }
        }.launchIn(s)
        session.launchGame.onEach { path ->
            Log.d(TAG, "netplay: launch $path")
            main.post { listener?.onLaunch(path) }
        }.launchIn(s)
        session.connectionLost.onEach { ended("lost") }.launchIn(s)
        session.connectionErrors.onEach { ended(it) }.launchIn(s)
    }

    private var starter: Job? = null

    @Volatile
    private var playerCount = 0

    @Volatile
    private var lastPlayers: List<org.dolphinemu.dolphinemu.features.netplay.model.Player> = emptyList()

    /**
     * (owner, 2026-12-13: netplay and streaming together) the four GameCube ports / Wii Remotes over the phones: phone k
     * (in the order they came, the host first) plays port k, the ports past the phones go round them in turn (two
     * phones: 1 and 3 to the host, 2 and 4 to the other) — a phone's gamepads and the phones watching it play its extra
     * ports (PlayerPorts.netShare, the same rule on every phone)
     */
    private fun shareControllers(session: NetplaySession) {
        val phones = lastPlayers.sortedBy { it.pid }
        if (phones.isEmpty()) return
        val n = phones.size
        val ports = (0 until MAX_PLAYERS).map { p -> phones[if (p < n) p else (p - n) % n] }
        try {
            session.setControllerMapping(
                org.dolphinemu.dolphinemu.features.netplay.model.ControllerMapping(ports, ports)
            )
            Log.d(TAG, "netplay: ports " + ports.joinToString(", ") { it.pid.toString() })
        } catch (e: RuntimeException) {
            Log.w(TAG, "netplay: ports", e)
        }
    }

    @JvmStatic
    val players: Int
        get() = playerCount

    /** frames of input the host holds back (Dolphin's default 5 is for the internet; one Wi-Fi needs little) */
    private const val PAD_BUFFER = 2

    /** the most phones in one game: GameCube's four ports / four Wii Remotes */
    const val MAX_PLAYERS = 4

    /** after a phone came: how long the host waits for one more before starting (ms) */
    private const val MORE_MS = 15_000L

    /**
     * host (owner, 2026-12-13: as many phones as the game has players): the game starts on every phone once all four
     * are in, or a while after the last one came — each with the game
     */
    private suspend fun waitAndStart(session: NetplaySession) {
        var seen = 1
        var lastCame = System.currentTimeMillis()
        while (!session.isClosed) {
            delay(500)
            val now = playerCount
            if (now != seen) {
                seen = now
                lastCame = System.currentTimeMillis()
            }
            val full = now >= MAX_PLAYERS
            val waited = System.currentTimeMillis() - lastCame >= MORE_MS
            if (now >= 2 && (full || waited) && session.doAllPlayersHaveGame()) {
                Log.d(TAG, "netplay: $now players have the game, start")
                shareControllers(session)
                delay(300)
                session.startGame()
                return
            }
        }
    }

    private fun ended(reason: String) {
        Log.d(TAG, "netplay: ended $reason")
        main.post { listener?.onEnded(reason) }
    }

    @JvmStatic
    fun close() {
        scope?.cancel()
        scope = null
        starter?.cancel()
        try {
            NetplayManager.activeSession?.closeBlocking()
        } catch (e: RuntimeException) {
            Log.w(TAG, "netplay close", e)
        }
    }
}
