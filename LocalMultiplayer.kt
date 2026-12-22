package com.example.shutoku

import android.content.Context
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

enum class LanMode {
    OFF,
    HOST,
    CLIENT
}

/**
 * Интерполированное состояние машины удалённого игрока для текущего кадра (0 аллокаций в onDrawFrame).
 */
class RemoteCarPose {
    var active: Boolean = false
    var slot: Int = -1
    var carId: CarId = CarId.SKYLINE_R34
    var x: Float = 0f
    var y: Float = 0f
    var z: Float = 0f
    var vx: Float = 0f
    var vz: Float = 0f
    var yaw: Float = 0f
    var pitch: Float = 0f
    var roll: Float = 0f
    var steerRad: Float = 0f
    var wheelSpinRad: Float = 0f
    var braking: Boolean = false
    var reversing: Boolean = false
    var headlightsOn: Boolean = true
    var inDriving: Boolean = false
    var driftDeg: Float = 0f
    var smokeIntensity: Float = 0f
    var flameIntensity: Float = 0f
    var flameLength: Float = 0.24f
    var paintIsStock: Boolean = true
    var paintFinish: PaintFinish = PaintFinish.METALLIC
    var paintR: Int = 255
    var paintG: Int = 255
    var paintB: Int = 255
    val stance = CarStance()
    val details = CarDetails()
}

/**
 * Локальный LAN-мультиплеер Shutoku Drift на чистых UDP-сокетах (2–4 игрока, без внешних серверов):
 * - Работает по общему Wi-Fi роутеру или через точку доступа одного из телефонов
 * - Подключение по 4-значному коду комнаты (автопоиск broadcast + subnet + шлюз точки доступа + запасной ручной IP)
 * - Компактный бинарный протокол (73 байт/пакет, 30 Гц) + плавная интерполяция с микробуфером 65 мс
 * - Один лёгкий фоновый поток на сокет, 0 аллокаций в игровом цикле рендера
 */
class LocalMultiplayer(context: Context) {
    companion object {
        const val MAX_PLAYERS = 4
        const val LAN_PORT = 47777
        private const val MAGIC = 0x53484431 // "SHD1"
        private const val PKT_DISCOVER_REQ: Byte = 1
        private const val PKT_DISCOVER_ACK: Byte = 2
        private const val PKT_STATE: Byte = 3
        private const val PKT_LEAVE: Byte = 4

        private const val STATE_PKT_SIZE = 73
        private const val SEND_INTERVAL_NS = 33_333_333L // 30 Гц
        private const val DISCOVER_INTERVAL_NS = 350_000_000L
        private const val PEER_TIMEOUT_NS = 3_800_000_000L
        private const val INTERP_DELAY_SEC = 0.065f
    }

    private class ClientEndpoint(
        var slot: Int,
        var clientId: Int,
        var address: InetAddress,
        var port: Int,
        var lastSeenNs: Long
    )

    private class PeerTrackSlot {
        var active: Boolean = false
        var lastRecvNs: Long = 0L
        var lastSeq: Int = -1
        var carId: CarId = CarId.SKYLINE_R34

        // Предыдущий и целевой снимки для плавной интерполяции
        var prevTimeNs: Long = 0L
        var targetTimeNs: Long = 0L
        var px = 0f; var py = 0f; var pz = 0f
        var pyaw = 0f; var ppitch = 0f; var proll = 0f
        var psteer = 0f; var pspin = 0f

        var tx = 0f; var ty = 0f; var tz = 0f
        var tvx = 0f; var tvz = 0f
        var tyaw = 0f; var tpitch = 0f; var troll = 0f
        var tsteer = 0f; var tspin = 0f
        var braking = false
        var reversing = false
        var headlightsOn = true
        var inDriving = false
        var driftDeg = 0f
        var psmoke = 0f
        var tsmoke = 0f
        var flamePeak = 0f
        var flameLen = 0.24f
        var flameRecvNs = 0L
        var paintIsStock = true
        var paintFinish = PaintFinish.METALLIC
        var paintR = 255
        var paintG = 255
        var paintB = 255
        val stance = CarStance()
        val details = CarDetails()

        fun reset() {
            active = false
            lastRecvNs = 0L
            lastSeq = -1
            inDriving = false
            psmoke = 0f
            tsmoke = 0f
            flamePeak = 0f
            flameRecvNs = 0L
            paintIsStock = true
            paintFinish = PaintFinish.METALLIC
            paintR = 255; paintG = 255; paintB = 255
            stance.set(0, 0, 0, 0, 0)
            details.set(0, 0, CarDetails.STOCK_TINT)
        }
    }

    private val appContext = context.applicationContext
    private val stateLock = Any()

    @Volatile var mode: LanMode = LanMode.OFF
        private set
    @Volatile var roomCode: Int = 0
        private set
    @Volatile var localSlot: Int = 0
        private set
    @Volatile var connectedToHost: Boolean = false
        private set
    @Volatile var playerCount: Int = 1
        private set
    @Volatile var hostMapId: MapId = MapId.SHUTOKU_CITY
        private set
    @Volatile var statusText: String = "Офлайн"
        private set

    val isActive: Boolean
        get() = mode != LanMode.OFF

    private val peers = Array(MAX_PLAYERS) { PeerTrackSlot() }
    private val hostClients = ArrayList<ClientEndpoint>(MAX_PLAYERS)

    // Локальное состояние игрока, публикуемое из GL-потока
    private var locCarId: CarId = CarId.SKYLINE_R34
    private var locMapId: MapId = MapId.SHUTOKU_CITY
    private var locX = 0f; private var locY = 0f; private var locZ = 0f
    private var locVx = 0f; private var locVz = 0f
    private var locYaw = 0f; private var locPitch = 0f; private var locRoll = 0f
    private var locSteer = 0f; private var locSpin = 0f
    private var locBraking = false; private var locReversing = false
    private var locInDriving = false; private var locDriftDeg = 0f
    private var locSmoke = 0f
    private var locFlamePeak = 0f
    private var locFlameLen = 0.24f
    private var locPaintStock = true
    private var locPaintFinishId = 0
    private var locPaintR = 255
    private var locPaintG = 255
    private var locPaintB = 255
    private val locStance = CarStance()
    private val locDetails = CarDetails()

    @Volatile private var running = false
    private var workerThread: Thread? = null
    private var socket: DatagramSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    private var localClientId: Int = Random().nextInt(0x7FFFFFFF) + 1
    private var manualHostIp: String = ""
    private var discoveredHostAddr: InetAddress? = null
    private var discoveredHostPort: Int = LAN_PORT
    private var hostLastSeenNs: Long = 0L
    private var txSeq: Int = 0

    fun hostRoom(mapId: MapId): Int {
        disconnect()
        val code = 1000 + Random().nextInt(9000)
        synchronized(stateLock) {
            mode = LanMode.HOST
            roomCode = code
            localSlot = 0
            connectedToHost = true
            hostMapId = mapId
            locMapId = mapId
            playerCount = 1
            hostClients.clear()
            for (p in peers) p.reset()
            statusText = "Комната $code • Ожидание (1/$MAX_PLAYERS)"
        }
        startWorker(isHost = true)
        return code
    }

    fun joinRoom(code: Int, hostIpOptional: String = "") {
        disconnect()
        val cleanCode = code.coerceIn(1000, 9999)
        synchronized(stateLock) {
            mode = LanMode.CLIENT
            roomCode = cleanCode
            localSlot = -1
            connectedToHost = false
            playerCount = 1
            manualHostIp = hostIpOptional.trim()
            discoveredHostAddr = null
            discoveredHostPort = LAN_PORT
            hostLastSeenNs = 0L
            localClientId = Random().nextInt(0x7FFFFFFF) + 1
            for (p in peers) p.reset()
            statusText = "Поиск комнаты $cleanCode..."
        }
        startWorker(isHost = false)
    }

    fun setHostMap(mapId: MapId) {
        synchronized(stateLock) {
            locMapId = mapId
            if (mode == LanMode.HOST) {
                hostMapId = mapId
            }
        }
    }

    fun disconnect() {
        val wasActive = running || mode != LanMode.OFF
        if (wasActive) {
            sendLeaveBurst()
        }
        running = false
        try {
            socket?.close()
        } catch (_: Throwable) {
        }
        socket = null
        val t = workerThread
        workerThread = null
        if (t != null && t !== Thread.currentThread()) {
            try {
                t.join(180)
            } catch (_: Throwable) {
            }
        }
        releaseMulticastLock()
        synchronized(stateLock) {
            mode = LanMode.OFF
            roomCode = 0
            localSlot = 0
            connectedToHost = false
            playerCount = 1
            hostClients.clear()
            discoveredHostAddr = null
            for (p in peers) p.reset()
            statusText = "Офлайн"
        }
    }

    fun publishLocalState(
        carId: CarId,
        mapId: MapId,
        x: Float, y: Float, z: Float,
        vx: Float, vz: Float,
        yaw: Float, pitch: Float, roll: Float,
        steerRad: Float, wheelSpinRad: Float,
        braking: Boolean, reversing: Boolean,
        inDriving: Boolean, driftDeg: Float,
        smokeIntensity: Float = 0f,
        flameIntensity: Float = 0f,
        flameLength: Float = 0.24f,
        paintIsStock: Boolean = true,
        paintFinishId: Int = 0,
        paintColorInt: Int = 0xFFFFFF,
        stance: CarStance,
        details: CarDetails
    ) {
        if (mode == LanMode.OFF) return
        synchronized(stateLock) {
            locCarId = carId
            locMapId = mapId
            if (mode == LanMode.HOST) hostMapId = mapId
            locX = x; locY = y; locZ = z
            locVx = vx; locVz = vz
            locYaw = yaw; locPitch = pitch; locRoll = roll
            locSteer = steerRad; locSpin = wheelSpinRad
            locBraking = braking; locReversing = reversing
            locInDriving = inDriving; locDriftDeg = driftDeg
            locSmoke = smokeIntensity.coerceIn(0f, 1f)
            // Фиксируем пик коротких вспышек выхлопа между 30 Гц тиками, чтобы соперники не пропускали отстрелы
            val fClamped = flameIntensity.coerceIn(0f, 1f)
            if (fClamped > locFlamePeak) {
                locFlamePeak = fClamped
                locFlameLen = flameLength.coerceIn(0.14f, 0.60f)
            }
            locPaintStock = paintIsStock
            locPaintFinishId = paintFinishId and 3
            locPaintR = (paintColorInt ushr 16) and 0xFF
            locPaintG = (paintColorInt ushr 8) and 0xFF
            locPaintB = paintColorInt and 0xFF
            locStance.copyFrom(stance)
            locDetails.copyFrom(details)
        }
    }

    /**
     * Заполняет переданный массив `outPoses` плавно интерполированными позициями всех удалённых игроков
     * в режиме езды (0 аллокаций на кадр!). Возвращает количество активных удалённых машин.
     */
    fun sampleRemotePoses(outPoses: Array<RemoteCarPose>): Int {
        if (mode == LanMode.OFF) return 0
        val nowNs = System.nanoTime()
        var count = 0
        synchronized(stateLock) {
            val mySlot = localSlot
            for (slot in 0 until MAX_PLAYERS) {
                if (slot == mySlot) continue
                val p = peers[slot]
                if (!p.active || !p.inDriving) continue
                if (nowNs - p.lastRecvNs > PEER_TIMEOUT_NS) {
                    p.reset()
                    continue
                }
                if (count >= outPoses.size) break
                val dst = outPoses[count]
                dst.active = true
                dst.slot = slot
                dst.carId = p.carId
                dst.braking = p.braking
                dst.reversing = p.reversing
                dst.headlightsOn = p.headlightsOn
                dst.inDriving = p.inDriving
                dst.driftDeg = p.driftDeg
                dst.paintIsStock = p.paintIsStock
                dst.paintFinish = p.paintFinish
                dst.paintR = p.paintR
                dst.paintG = p.paintG
                dst.paintB = p.paintB
                dst.stance.copyFrom(p.stance)
                dst.details.copyFrom(p.details)

                val renderTimeNs = nowNs - (INTERP_DELAY_SEC * 1_000_000_000f).toLong()
                val spanNs = (p.targetTimeNs - p.prevTimeNs).coerceAtLeast(1_000_000L)
                if (renderTimeNs <= p.targetTimeNs) {
                    val alpha = ((renderTimeNs - p.prevTimeNs).toFloat() / spanNs.toFloat()).coerceIn(0f, 1f)
                    dst.x = p.px + (p.tx - p.px) * alpha
                    dst.y = p.py + (p.ty - p.py) * alpha
                    dst.z = p.pz + (p.tz - p.pz) * alpha
                    dst.yaw = lerpAngle(p.pyaw, p.tyaw, alpha)
                    dst.pitch = p.ppitch + (p.tpitch - p.ppitch) * alpha
                    dst.roll = p.proll + (p.troll - p.proll) * alpha
                    dst.steerRad = p.psteer + (p.tsteer - p.psteer) * alpha
                    dst.wheelSpinRad = p.pspin + (p.tspin - p.pspin) * alpha
                    dst.smokeIntensity = p.psmoke + (p.tsmoke - p.psmoke) * alpha
                } else {
                    // Короткая линейная экстраполяция по скорости (макс. 85 мс); при почти нулевой скорости фиксируем позицию без дрожания
                    val vSq = p.tvx * p.tvx + p.tvz * p.tvz
                    val extraSec = if (vSq > 0.04f) ((renderTimeNs - p.targetTimeNs) / 1e9f).coerceIn(0f, 0.085f) else 0f
                    dst.x = p.tx + p.tvx * extraSec
                    dst.y = p.ty
                    dst.z = p.tz + p.tvz * extraSec
                    dst.yaw = p.tyaw
                    dst.pitch = p.tpitch
                    dst.roll = p.troll
                    dst.steerRad = p.tsteer
                    dst.wheelSpinRad = p.tspin
                    dst.smokeIntensity = p.tsmoke
                }
                // Плавное затухание вспышки выхлопа соперника (115 мс) для плавного отображения при 30 Гц сети
                if (p.flamePeak > 0.02f && p.flameRecvNs > 0L) {
                    val ageSec = (nowNs - p.flameRecvNs) / 1e9f
                    if (ageSec in 0f..0.115f) {
                        val tRem = 1f - (ageSec / 0.115f)
                        dst.flameIntensity = p.flamePeak * tRem * tRem
                        dst.flameLength = p.flameLen
                    } else {
                        p.flamePeak = 0f
                        dst.flameIntensity = 0f
                        dst.flameLength = 0.24f
                    }
                } else {
                    dst.flameIntensity = 0f
                    dst.flameLength = 0.24f
                }
                dst.vx = p.tvx
                dst.vz = p.tvz
                count++
            }
        }
        for (k in count until outPoses.size) {
            outPoses[k].active = false
        }
        return count
    }

    fun getLocalIpAddress(): String {
        try {
            var fallback: String? = null
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return "нет Wi-Fi"
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan")) {
                            return ip
                        }
                        if (fallback == null) fallback = ip
                    }
                }
            }
            return fallback ?: "нет Wi-Fi"
        } catch (_: Throwable) {
            return "нет Wi-Fi"
        }
    }

    private fun startWorker(isHost: Boolean) {
        acquireMulticastLock()
        running = true
        val th = Thread({
            val sock = try {
                if (isHost) {
                    DatagramSocket(null).apply {
                        reuseAddress = true
                        broadcast = true
                        bind(InetSocketAddress(LAN_PORT))
                        soTimeout = 20
                    }
                } else {
                    DatagramSocket().apply {
                        reuseAddress = true
                        broadcast = true
                        soTimeout = 20
                    }
                }
            } catch (t: Throwable) {
                synchronized(stateLock) {
                    statusText = "Ошибка сети: ${t.message}"
                    mode = LanMode.OFF
                }
                running = false
                return@Thread
            }
            socket = sock

            val rxArr = ByteArray(256)
            val rxPkt = DatagramPacket(rxArr, rxArr.size)
            val txBuf = ByteBuffer.allocate(128).order(ByteOrder.BIG_ENDIAN)
            var lastSendNs = 0L
            var lastDiscoverNs = 0L

            try {
                while (running && !sock.isClosed) {
                    val nowNs = System.nanoTime()

                    // 1. Принимаем все пришедшие UDP-пакеты (до 16 за итерацию)
                    var drained = 0
                    while (drained < 16 && running) {
                        rxPkt.length = rxArr.size
                        try {
                            sock.receive(rxPkt)
                            drained++
                            handlePacket(sock, rxArr, rxPkt.length, rxPkt.address, rxPkt.port, nowNs, txBuf)
                        } catch (_: SocketTimeoutException) {
                            break
                        } catch (_: Throwable) {
                            break
                        }
                    }

                    // 2. Периодическая отправка и проверка таймаутов
                    if (isHost) {
                        pruneHostClients(nowNs)
                        if (nowNs - lastSendNs >= SEND_INTERVAL_NS) {
                            lastSendNs = nowNs
                            sendHostStateToClients(sock, txBuf)
                        }
                    } else {
                        if (!connectedToHost) {
                            if (nowNs - lastDiscoverNs >= DISCOVER_INTERVAL_NS) {
                                lastDiscoverNs = nowNs
                                sendDiscoverProbes(sock, txBuf)
                            }
                        } else {
                            if (hostLastSeenNs > 0L && nowNs - hostLastSeenNs > PEER_TIMEOUT_NS) {
                                synchronized(stateLock) {
                                    connectedToHost = false
                                    playerCount = 1
                                    for (p in peers) p.reset()
                                    statusText = "Связь потеряна • Поиск $roomCode..."
                                }
                            } else if (nowNs - lastSendNs >= SEND_INTERVAL_NS) {
                                lastSendNs = nowNs
                                sendClientStateToHost(sock, txBuf)
                            }
                        }
                    }
                }
            } finally {
                try {
                    sock.close()
                } catch (_: Throwable) {
                }
            }
        }, "shutoku-lan-udp")
        th.isDaemon = true
        workerThread = th
        th.start()
    }

    private fun handlePacket(
        sock: DatagramSocket,
        data: ByteArray,
        len: Int,
        srcAddr: InetAddress,
        srcPort: Int,
        nowNs: Long,
        txBuf: ByteBuffer
    ) {
        if (len < 7) return
        val bb = ByteBuffer.wrap(data, 0, len).order(ByteOrder.BIG_ENDIAN)
        if (bb.int != MAGIC) return
        val pktType = bb.get()
        val pktCode = bb.short.toInt() and 0xFFFF
        if (pktCode != roomCode) return

        when (pktType) {
            PKT_DISCOVER_REQ -> {
                if (mode != LanMode.HOST || len < 11) return
                val clientId = bb.int
                val assignedSlot: Int
                val mapIdx: Int
                val cnt: Int
                synchronized(stateLock) {
                    var ep = hostClients.firstOrNull { it.clientId == clientId }
                    if (ep != null) {
                        ep.address = srcAddr
                        ep.port = srcPort
                        ep.lastSeenNs = nowNs
                    } else {
                        val freeSlot = findFreeHostSlot()
                        if (freeSlot < 0) return // Комната заполнена (4/4)
                        ep = ClientEndpoint(freeSlot, clientId, srcAddr, srcPort, nowNs)
                        hostClients.add(ep)
                    }
                    assignedSlot = ep.slot
                    mapIdx = hostMapId.index
                    cnt = 1 + hostClients.size
                    playerCount = cnt
                    statusText = "Комната $roomCode • Игроков: $cnt/$MAX_PLAYERS"
                }
                txBuf.clear()
                txBuf.putInt(MAGIC)
                txBuf.put(PKT_DISCOVER_ACK)
                txBuf.putShort(roomCode.toShort())
                txBuf.put(mapIdx.toByte())
                txBuf.put(assignedSlot.toByte())
                txBuf.put(cnt.toByte())
                val outLen = txBuf.position()
                try {
                    sock.send(DatagramPacket(txBuf.array(), outLen, srcAddr, srcPort))
                } catch (_: Throwable) {
                }
            }

            PKT_DISCOVER_ACK -> {
                if (mode != LanMode.CLIENT || len < 10) return
                val mapIdx = bb.get().toInt() and 0xFF
                val slot = bb.get().toInt() and 0xFF
                val cnt = (bb.get().toInt() and 0xFF).coerceIn(1, MAX_PLAYERS)
                if (slot !in 1 until MAX_PLAYERS) return
                synchronized(stateLock) {
                    discoveredHostAddr = srcAddr
                    discoveredHostPort = srcPort
                    hostLastSeenNs = nowNs
                    localSlot = slot
                    connectedToHost = true
                    hostMapId = MapId.values().getOrElse(mapIdx) { MapId.SHUTOKU_CITY }
                    playerCount = cnt
                    statusText = "Подключено ($roomCode) • Игроков: $cnt/$MAX_PLAYERS"
                }
            }

            PKT_STATE -> {
                if (len < STATE_PKT_SIZE) return
                val senderSlot = bb.get().toInt() and 0xFF
                val carIdx = bb.get().toInt() and 0xFF
                val mapIdx = bb.get().toInt() and 0xFF
                val flags = bb.get().toInt() and 0xFF
                val seq = bb.int
                val x = bb.float; val y = bb.float; val z = bb.float
                val vx = bb.float; val vz = bb.float
                val yaw = bb.float; val pitch = bb.float; val roll = bb.float
                val steer = bb.float; val spin = bb.float
                val driftDeg = bb.float
                val smoke = (bb.get().toInt() and 0xFF) / 255f
                val flame = (bb.get().toInt() and 0xFF) / 255f
                val flameLen = ((bb.get().toInt() and 0xFF) / 255f) * 0.60f
                val paintMeta = bb.get().toInt() and 0xFF
                val pR = bb.get().toInt() and 0xFF
                val pG = bb.get().toInt() and 0xFF
                val pB = bb.get().toInt() and 0xFF
                val rideMm = bb.get().toInt()
                val frontSteps = bb.get().toInt() and 0xFF
                val rearSteps = bb.get().toInt() and 0xFF
                val frontMm = bb.get().toInt()
                val rearMm = bb.get().toInt()
                val detailsColorsByte = bb.get().toInt() and 0xFF
                val windowTintByte = bb.get().toInt() and 0xFF
                if (bb.position() != STATE_PKT_SIZE) return

                if (senderSlot !in 0 until MAX_PLAYERS) return
                if (senderSlot == localSlot) return

                val carId = CarCatalog.ALL.firstOrNull { it.id.index == carIdx }?.id ?: CarId.SKYLINE_R34
                val braking = (flags and 1) != 0
                val reversing = (flags and 2) != 0
                val inDriving = (flags and 4) != 0
                val headlights = (flags and 8) != 0

                val relayTargets: List<ClientEndpoint>?
                synchronized(stateLock) {
                    if (mode == LanMode.CLIENT && senderSlot == 0) {
                        hostLastSeenNs = nowNs
                        hostMapId = MapId.values().getOrElse(mapIdx) { MapId.SHUTOKU_CITY }
                    }
                    if (mode == LanMode.HOST) {
                        val ep = hostClients.firstOrNull { it.slot == senderSlot }
                        if (ep != null) {
                            ep.address = srcAddr
                            ep.port = srcPort
                            ep.lastSeenNs = nowNs
                        }
                    }

                    val p = peers[senderSlot]
                    // Защита от старых пришедших не по порядку UDP-пакетов
                    if (p.active && seq < p.lastSeq && (p.lastSeq - seq) < 1000) {
                        return
                    }
                    p.lastSeq = seq
                    p.lastRecvNs = nowNs
                    p.carId = carId
                    p.braking = braking
                    p.reversing = reversing
                    p.inDriving = inDriving
                    p.headlightsOn = headlights
                    p.driftDeg = driftDeg
                    p.paintIsStock = (paintMeta and 1) == 0
                    p.paintFinish = PaintFinish.fromId((paintMeta ushr 1) and 3)
                    p.paintR = pR
                    p.paintG = pG
                    p.paintB = pB
                    p.stance.set(rideMm, frontSteps, rearSteps, frontMm, rearMm)
                    p.details.set(detailsColorsByte and 0x0F, detailsColorsByte ushr 4, windowTintByte)

                    val jumpDistSq = (x - p.tx) * (x - p.tx) + (z - p.tz) * (z - p.tz)
                    if (!p.active || jumpDistSq > 400f) {
                        p.prevTimeNs = nowNs - SEND_INTERVAL_NS
                        p.targetTimeNs = nowNs
                        p.px = x; p.py = y; p.pz = z
                        p.pyaw = yaw; p.ppitch = pitch; p.proll = roll
                        p.psteer = steer; p.pspin = spin
                        p.psmoke = smoke
                    } else {
                        p.prevTimeNs = p.targetTimeNs
                        p.targetTimeNs = nowNs
                        p.px = p.tx; p.py = p.ty; p.pz = p.tz
                        p.pyaw = p.tyaw; p.ppitch = p.tpitch; p.proll = p.troll
                        p.psteer = p.tsteer; p.pspin = p.tspin
                        p.psmoke = p.tsmoke
                    }
                    p.tx = x; p.ty = y; p.tz = z
                    p.tvx = vx; p.tvz = vz
                    p.tyaw = yaw; p.tpitch = pitch; p.troll = roll
                    p.tsteer = steer; p.tspin = spin
                    p.tsmoke = smoke
                    if (flame > 0.05f) {
                        p.flamePeak = if (flame > p.flamePeak * 0.5f) flame else p.flamePeak * 0.5f
                        p.flameLen = flameLen.coerceIn(0.14f, 0.55f)
                        p.flameRecvNs = nowNs
                    }
                    p.active = true

                    if (mode == LanMode.CLIENT) {
                        var activeOthers = 0
                        for (k in 0 until MAX_PLAYERS) {
                            if (k != localSlot && peers[k].active && (nowNs - peers[k].lastRecvNs <= PEER_TIMEOUT_NS)) {
                                activeOthers++
                            }
                        }
                        playerCount = (1 + activeOthers).coerceIn(1, MAX_PLAYERS)
                        statusText = "Комната $roomCode • Игроков: $playerCount/$MAX_PLAYERS"
                        relayTargets = null
                    } else {
                        relayTargets = if (hostClients.size > 1) ArrayList(hostClients) else null
                    }
                }

                // Хост ретранслирует пакет клиента всем остальным участникам комнаты
                if (relayTargets != null) {
                    for (ep in relayTargets) {
                        if (ep.slot == senderSlot) continue
                        try {
                            sock.send(DatagramPacket(data, STATE_PKT_SIZE, ep.address, ep.port))
                        } catch (_: Throwable) {
                        }
                    }
                }
            }

            PKT_LEAVE -> {
                if (len < 8) return
                val leavingSlot = bb.get().toInt() and 0xFF
                synchronized(stateLock) {
                    if (leavingSlot in 0 until MAX_PLAYERS) {
                        peers[leavingSlot].reset()
                    }
                    if (mode == LanMode.HOST) {
                        hostClients.removeAll { it.slot == leavingSlot }
                        playerCount = 1 + hostClients.size
                        statusText = "Комната $roomCode • Игроков: $playerCount/$MAX_PLAYERS"
                    } else if (mode == LanMode.CLIENT && leavingSlot == 0) {
                        connectedToHost = false
                        playerCount = 1
                        for (p in peers) p.reset()
                        statusText = "Хост закрыл комнату $roomCode"
                    }
                }
            }
        }
    }

    private fun findFreeHostSlot(): Int {
        for (slot in 1 until MAX_PLAYERS) {
            if (hostClients.none { it.slot == slot }) return slot
        }
        return -1
    }

    private fun pruneHostClients(nowNs: Long) {
        synchronized(stateLock) {
            var changed = false
            val it = hostClients.iterator()
            while (it.hasNext()) {
                val ep = it.next()
                if (nowNs - ep.lastSeenNs > PEER_TIMEOUT_NS) {
                    peers[ep.slot].reset()
                    it.remove()
                    changed = true
                }
            }
            if (changed) {
                playerCount = 1 + hostClients.size
                statusText = if (playerCount > 1) {
                    "Комната $roomCode • Игроков: $playerCount/$MAX_PLAYERS"
                } else {
                    "Комната $roomCode • Ожидание (1/$MAX_PLAYERS)"
                }
            }
        }
    }

    private fun packLocalState(txBuf: ByteBuffer): Int {
        txBuf.clear()
        synchronized(stateLock) {
            txSeq++
            var flags = 8 // headlightsOn
            if (locBraking) flags = flags or 1
            if (locReversing) flags = flags or 2
            if (locInDriving) flags = flags or 4

            txBuf.putInt(MAGIC)
            txBuf.put(PKT_STATE)
            txBuf.putShort(roomCode.toShort())
            txBuf.put(localSlot.toByte())
            txBuf.put(locCarId.index.toByte())
            txBuf.put(locMapId.index.toByte())
            txBuf.put(flags.toByte())
            txBuf.putInt(txSeq)
            txBuf.putFloat(locX); txBuf.putFloat(locY); txBuf.putFloat(locZ)
            txBuf.putFloat(locVx); txBuf.putFloat(locVz)
            txBuf.putFloat(locYaw); txBuf.putFloat(locPitch); txBuf.putFloat(locRoll)
            txBuf.putFloat(locSteer); txBuf.putFloat(locSpin)
            txBuf.putFloat(locDriftDeg)
            val smokeByte = (locSmoke * 255f).toInt().coerceIn(0, 255).toByte()
            val flameByte = (locFlamePeak * 255f).toInt().coerceIn(0, 255).toByte()
            val flameLenByte = ((locFlameLen / 0.60f) * 255f).toInt().coerceIn(0, 255).toByte()
            txBuf.put(smokeByte)
            txBuf.put(flameByte)
            txBuf.put(flameLenByte)
            val paintMeta = (if (locPaintStock) 0 else 1) or ((locPaintFinishId and 3) shl 1)
            txBuf.put(paintMeta.toByte())
            txBuf.put(locPaintR.toByte())
            txBuf.put(locPaintG.toByte())
            txBuf.put(locPaintB.toByte())
            txBuf.put(locStance.rideHeightMm.toByte())
            txBuf.put(locStance.frontSteps.toByte())
            txBuf.put(locStance.rearSteps.toByte())
            txBuf.put(locStance.frontOffsetMm.toByte())
            txBuf.put(locStance.rearOffsetMm.toByte())
            val detailsColorsByte = (locDetails.rimColorIdx and 0x0F) or
                ((locDetails.caliperColorIdx and 0x0F) shl 4)
            txBuf.put(detailsColorsByte.toByte())
            txBuf.put(locDetails.windowTintPct.toByte())
            check(txBuf.position() == STATE_PKT_SIZE)
            locFlamePeak = 0f
        }
        return txBuf.position()
    }

    private fun sendHostStateToClients(sock: DatagramSocket, txBuf: ByteBuffer) {
        val targets: List<ClientEndpoint>
        synchronized(stateLock) {
            if (hostClients.isEmpty()) return
            targets = ArrayList(hostClients)
        }
        val len = packLocalState(txBuf)
        val arr = txBuf.array()
        for (ep in targets) {
            try {
                sock.send(DatagramPacket(arr, len, ep.address, ep.port))
            } catch (_: Throwable) {
            }
        }
    }

    private fun sendClientStateToHost(sock: DatagramSocket, txBuf: ByteBuffer) {
        val addr: InetAddress
        val port: Int
        synchronized(stateLock) {
            addr = discoveredHostAddr ?: return
            port = discoveredHostPort
        }
        val len = packLocalState(txBuf)
        try {
            sock.send(DatagramPacket(txBuf.array(), len, addr, port))
        } catch (_: Throwable) {
        }
    }

    private fun sendDiscoverProbes(sock: DatagramSocket, txBuf: ByteBuffer) {
        txBuf.clear()
        txBuf.putInt(MAGIC)
        txBuf.put(PKT_DISCOVER_REQ)
        txBuf.putShort(roomCode.toShort())
        txBuf.putInt(localClientId)
        val len = txBuf.position()
        val arr = txBuf.array()

        val targets = LinkedHashSet<InetAddress>(8)
        // 1. Ручной IP (если пользователь ввёл)
        val manual = manualHostIp
        if (manual.isNotEmpty()) {
            try {
                targets.add(InetAddress.getByName(manual))
            } catch (_: Throwable) {
            }
        }
        // 2. Общий широковещательный адрес 255.255.255.255
        try {
            targets.add(InetAddress.getByName("255.255.255.255"))
        } catch (_: Throwable) {
        }
        // 3. Широковещательные адреса всех активных интерфейсов (Wi-Fi и точка доступа)
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ia in iface.interfaceAddresses) {
                    val bc = ia.broadcast
                    if (bc is Inet4Address) targets.add(bc)
                }
            }
        } catch (_: Throwable) {
        }
        // 4. IP шлюза Wi-Fi / точки доступа (на Android это напрямую IP телефона-хоста!)
        try {
            val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val gw = wm?.dhcpInfo?.gateway ?: 0
            if (gw != 0) {
                val bytes = byteArrayOf(
                    (gw and 0xFF).toByte(),
                    ((gw ushr 8) and 0xFF).toByte(),
                    ((gw ushr 16) and 0xFF).toByte(),
                    ((gw ushr 24) and 0xFF).toByte()
                )
                targets.add(InetAddress.getByAddress(bytes))
            }
        } catch (_: Throwable) {
        }

        for (addr in targets) {
            try {
                sock.send(DatagramPacket(arr, len, addr, LAN_PORT))
            } catch (_: Throwable) {
            }
        }
    }

    private fun sendLeaveBurst() {
        val sock = socket ?: return
        val code = roomCode
        val slot = localSlot
        if (code <= 0 || slot < 0) return
        val bb = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
        bb.putInt(MAGIC)
        bb.put(PKT_LEAVE)
        bb.putShort(code.toShort())
        bb.put(slot.toByte())
        val arr = bb.array()
        try {
            if (mode == LanMode.HOST) {
                val targets = synchronized(stateLock) { ArrayList(hostClients) }
                for (ep in targets) {
                    sock.send(DatagramPacket(arr, arr.size, ep.address, ep.port))
                }
            } else if (mode == LanMode.CLIENT) {
                val addr = discoveredHostAddr
                if (addr != null) {
                    sock.send(DatagramPacket(arr, arr.size, addr, discoveredHostPort))
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun acquireMulticastLock() {
        try {
            val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            if (multicastLock == null) {
                multicastLock = wm.createMulticastLock("shutoku_lan_lock").apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) {
                multicastLock?.acquire()
            }
        } catch (_: Throwable) {
        }
    }

    private fun releaseMulticastLock() {
        try {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        } catch (_: Throwable) {
        }
    }

    private fun lerpAngle(a: Float, b: Float, t: Float): Float {
        val diff = atan2(sin(b - a), cos(b - a))
        return a + diff * t
    }
}
