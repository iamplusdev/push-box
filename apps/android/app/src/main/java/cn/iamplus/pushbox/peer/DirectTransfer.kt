package cn.iamplus.pushbox.peer

import cn.iamplus.pushbox.App
import cn.iamplus.pushbox.data.Identity
import cn.iamplus.pushbox.net.DeviceMessageFrame
import dev.pushbox.core.crypto.AesGcm
import dev.pushbox.core.crypto.B64
import dev.pushbox.core.crypto.Ed25519
import dev.pushbox.core.crypto.Hashes
import dev.pushbox.core.crypto.Hkdf
import dev.pushbox.core.crypto.X25519
import dev.pushbox.core.protocol.Json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections

/**
 * 设备间直传（局域网 / 原生 IPv6）。服务端只做目录：它从不下发文件字节，
 * 文本与文件元数据走加密 WS，正文由发送端直接连到接收端的监听端口。
 *
 * 握手是「带签名的明文 JSON」，双方身份都用同一 Space 设备列表里的公钥校验；
 * 之后每个方向各派生一把 AES-256-GCM 密钥（HKDF 不同 info），数据帧用帧序号当 nonce/AAD，
 * 与 pbcore 的 AesGcm 完全一致。canonical 与 Windows 侧 [PeerCanonical] 必须逐字节一致。
 */
class DirectTransfer(private val app: App) {

    private var scope = newScope()
    private val random = SecureRandom()

    @Volatile
    private var server: ServerSocket? = null

    /** 监听端口；0 表示还没起来。 */
    @Volatile
    var port: Int = 0
        private set

    data class TransferState(
        val msgId: String,
        val peerId: String,
        val fileName: String,
        val total: Long,
        val done: Long,
        /** connecting / sending / receiving / sent / received / failed */
        val status: String,
        val error: String? = null,
        val host: String? = null,
    )

    val transfers = MutableStateFlow<Map<String, TransferState>>(emptyMap())

    /** 收到的文件按 msgId 归档；聊天页据此显示「打开」。 */
    val received = MutableStateFlow<Map<String, File>>(emptyMap())

    fun start() {
        if (!scope.isActive) scope = newScope()
        val live = server ?: run {
            val socket = ServerSocket(0)
            server = socket
            port = socket.localPort
            scope.launch { acceptLoop(socket) }
            socket
        }
        check(live.isBound)
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        port = 0
    }

    /** 把当前的监听端口与本机地址登记到服务端，供同 Space 设备取用。 */
    suspend fun register(identity: Identity) {
        if (port == 0) return
        val hosts = localHosts()
        if (hosts.isEmpty()) return
        runCatching { app.api(identity).registerDirect(identity, port, hosts) }
    }

    /** 发送端入口：先查对端公钥/直连地址，逐条试到通为止；失败由这里回报 file-status=failed。 */
    fun send(identity: Identity, peerId: String, message: DeviceMessageFrame, file: File,
        mime: String) {
        scope.launch {
            setState(TransferState(message.msgId, peerId, message.fileName ?: file.name,
                file.length(), 0, "connecting"))
            try {
                val peer = app.api(identity).listDevices(identity).firstOrNull { it.deviceId == peerId }
                    ?: error("对方设备不在空间内")
                val endpoint = peer.direct ?: error("对方未开直连（可能不在线）")
                val signPub = peer.signPubkey?.let { B64.dec(it) } ?: error("缺少对方签名公钥")
                val encPub = peer.encPubkey?.let { B64.dec(it) } ?: error("缺少对方传输公钥")
                val hosts = endpoint.lanHosts + endpoint.globalHosts
                if (hosts.isEmpty()) error("对方没有可用直连地址")

                var lastError: Exception? = null
                for (host in hosts) {
                    try {
                        transfer(identity, peerId, message, file, mime, host, endpoint.port,
                            signPub, encPub)
                        return@launch
                    } catch (e: Exception) {
                        lastError = e
                    }
                }
                error(lastError?.message ?: "直连失败")
            } catch (e: Exception) {
                updateState(message.msgId) { it.copy(status = "failed", error = e.message) }
                runCatching {
                    app.api(identity).updateDeviceFileStatus(identity, peerId, message.msgId, "failed")
                }
            }
        }
    }

    private suspend fun transfer(identity: Identity, peerId: String, message: DeviceMessageFrame,
        file: File, mime: String, host: String, port: Int, peerSignPub: ByteArray,
        peerEncPub: ByteArray) = withContext(Dispatchers.IO) {
        val msgId = message.msgId
        val sha = message.fileSha256 ?: sha256Of(file)
        val eph = X25519.generate()
        val nonce = ByteArray(16).also(random::nextBytes)
        val ts = System.currentTimeMillis()
        val hello = Json.MAPPER.createObjectNode().apply {
            put("magic", MAGIC)
            put("v", 1)
            put("msg_id", msgId)
            put("from", identity.deviceId)
            put("to", peerId)
            put("ts", ts)
            put("nonce", B64.enc(nonce))
            put("eph_pub", B64.enc(eph.publicKey()))
            putObject("file").apply {
                put("name", message.fileName.orEmpty())
                put("size", file.length())
                put("mime", mime)
                put("sha256", sha)
            }
            put("sig", B64.enc(Ed25519.sign(identity.signPrivate,
                PeerCanonical.hello(identity.deviceId, peerId, msgId, ts, nonce,
                    eph.publicKey(), message.fileName.orEmpty(), file.length(), sha, 0))))
        }

        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MILLIS)
            socket.soTimeout = HANDSHAKE_TIMEOUT_MILLIS
            val input = DataInputStream(socket.getInputStream().buffered())
            val output = DataOutputStream(socket.getOutputStream().buffered())
            writeFrame(output, Json.write(hello).toByteArray(Charsets.UTF_8))

            val accept = readFrame(input, MAX_HANDSHAKE_BYTES)
            val reply = runCatching { Json.MAPPER.readTree(accept) }.getOrNull()
                ?: error("对方握手不是 JSON")
            if (reply.path("ok").asBoolean(false).not()) {
                error(reply.path("error").asText("对方拒绝直连"))
            }
            if (reply.path("magic").asText() != MAGIC || reply.path("v").asInt() != 1) {
                error("直连协议版本不一致")
            }
            val replyTs = reply.path("ts").asLong()
            if (kotlin.math.abs(System.currentTimeMillis() - replyTs) > CLOCK_SKEW_MILLIS) {
                error("对方时钟偏差过大")
            }
            val replyNonce = B64.dec(reply.path("nonce").asText())
            val replyEph = B64.dec(reply.path("eph_pub").asText())
            val offset = reply.path("offset").asLong()
            if (offset < 0 || offset > file.length()) error("对方续传偏移非法")
            val complete = reply.path("complete").asBoolean(false)
            val signed = PeerCanonical.accept(identity.deviceId, peerId, msgId, replyTs, replyNonce,
                replyEph, offset, sha, complete)
            if (!Ed25519.verify(peerSignPub, signed, B64.dec(reply.path("sig").asText()))) {
                error("对方身份签名无效")
            }
            if (complete) {
                updateState(msgId) { it.copy(status = "sent", done = file.length()) }
                runCatching {
                    app.api(identity).updateDeviceFileStatus(identity, peerId, msgId, "sent")
                }
                return@use
            }

            val shared = X25519.agree(eph.privateKey(), replyEph)
            // 两个方向各一把钥匙：salt 用发起端 nonce，收发端都能从握手拿到同一个值。
            val c2s = Hkdf.derive(shared, nonce, C2S_INFO, AesGcm.KEY_BYTES)
            val s2c = Hkdf.derive(shared, nonce, S2C_INFO, AesGcm.KEY_BYTES)
            socket.soTimeout = DATA_TIMEOUT_MILLIS

            val hash = MessageDigest.getInstance("SHA-256")
            var sent = offset
            if (offset > 0) {
                file.inputStream().use { ins ->
                    val buf = ByteArray(CHUNK_BYTES)
                    var left = offset
                    while (left > 0) {
                        val n = ins.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n < 0) break
                        hash.update(buf, 0, n)
                        left -= n
                    }
                }
            }
            updateState(msgId) { it.copy(status = "sending", done = sent, host = host) }
            file.inputStream().use { ins ->
                ins.channel.position(offset)
                val buf = ByteArray(CHUNK_BYTES)
                var index = offset / CHUNK_BYTES
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    hash.update(buf, 0, n)
                    val sealed = AesGcm.seal(c2s, index, buf.copyOf(n))
                    writeFrame(output, sealed)
                    index += 1
                    sent += n
                    updateState(msgId) { it.copy(status = "sending", done = sent) }
                }
            }
            writeFrame(output, ByteArray(0))

            val ackRaw = readFrame(input, MAX_ACK_BYTES)
            val ack = AesGcm.open(s2c, 0, ackRaw)?.let { Json.MAPPER.readTree(it) }
                ?: error("对方回执解密失败")
            if (ack.path("ok").asBoolean(false).not()) {
                error(ack.path("error").asText("对方校验失败"))
            }
            if (Hashes.toHex(hash.digest()) != sha.lowercase()) {
                error("发送端文件哈希在传输中变化")
            }
            updateState(msgId) { it.copy(status = "sent", done = file.length()) }
            runCatching {
                app.api(identity).updateDeviceFileStatus(identity, peerId, msgId, "sent")
            }
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            val client = runCatching { socket.accept() }.getOrNull() ?: break
            scope.launch { runCatching { receive(client) } }
        }
    }

    private suspend fun receive(socket: Socket) = withContext(Dispatchers.IO) {
        socket.use {
            it.soTimeout = HANDSHAKE_TIMEOUT_MILLIS
            val input = DataInputStream(it.getInputStream().buffered())
            val output = DataOutputStream(it.getOutputStream().buffered())
            val hello = runCatching { Json.MAPPER.readTree(readFrame(input, MAX_HANDSHAKE_BYTES)) }
                .getOrNull() ?: return@use
            if (hello.path("magic").asText() != MAGIC || hello.path("v").asInt() != 1) return@use

            val identity = app.identity.load() ?: return@use
            val from = hello.path("from").asText()
            val to = hello.path("to").asText()
            val msgId = hello.path("msg_id").asText()
            if (to != identity.deviceId || from.isBlank() || msgId.isBlank()) return@use
            val ts = hello.path("ts").asLong()
            if (kotlin.math.abs(System.currentTimeMillis() - ts) > CLOCK_SKEW_MILLIS) return@use

            val peer = runCatching {
                app.api(identity).listDevices(identity).firstOrNull { d -> d.deviceId == from }
            }.getOrNull() ?: return@use
            val peerSign = peer.signPubkey?.let { B64.dec(it) } ?: return@use
            val nonce = B64.dec(hello.path("nonce").asText())
            val ephPub = B64.dec(hello.path("eph_pub").asText())
            val name = hello.path("file").path("name").asText("")
            val size = hello.path("file").path("size").asLong(-1)
            val sha = hello.path("file").path("sha256").asText("")
            if (name.isBlank() || size < 0 || sha.length != 64) return@use
            val signed = PeerCanonical.hello(from, to, msgId, ts, nonce, ephPub, name, size, sha, 0)
            if (!Ed25519.verify(peerSign, signed, B64.dec(hello.path("sig").asText()))) return@use

            val target = receivedFile(msgId, name)
            val part = File(target.parentFile, target.name + ".part")
            var offset = part.length().coerceAtMost(size)
            val complete = target.length() == size && shaOf(target) == sha
            if (complete) offset = size

            val eph = X25519.generate()
            val replyNonce = ByteArray(16).also(random::nextBytes)
            val replyTs = System.currentTimeMillis()
            val reply = Json.MAPPER.createObjectNode().apply {
                put("magic", MAGIC)
                put("v", 1)
                put("ok", true)
                put("device_id", identity.deviceId)
                put("ts", replyTs)
                put("nonce", B64.enc(replyNonce))
                put("eph_pub", B64.enc(eph.publicKey()))
                put("offset", offset)
                put("complete", complete)
                put("sig", B64.enc(Ed25519.sign(identity.signPrivate,
                    PeerCanonical.accept(from, to, msgId, replyTs, replyNonce, eph.publicKey(),
                        offset, sha, complete))))
            }
            writeFrame(output, Json.write(reply).toByteArray(Charsets.UTF_8))
            if (complete) {
                markReceived(msgId, target)
                return@use
            }

            target.parentFile?.mkdirs()
            val shared = X25519.agree(eph.privateKey(), ephPub)
            val c2s = Hkdf.derive(shared, nonce, C2S_INFO, AesGcm.KEY_BYTES)
            val s2c = Hkdf.derive(shared, nonce, S2C_INFO, AesGcm.KEY_BYTES)
            it.soTimeout = DATA_TIMEOUT_MILLIS

            val hash = MessageDigest.getInstance("SHA-256")
            if (offset > 0 && part.exists()) {
                part.inputStream().use { ins ->
                    val buf = ByteArray(CHUNK_BYTES)
                    var left = offset
                    while (left > 0) {
                        val n = ins.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n < 0) break
                        hash.update(buf, 0, n)
                        left -= n
                    }
                }
            }
            setState(TransferState(msgId, from, name, size, offset, "receiving"))
            java.io.RandomAccessFile(part, "rw").use { raf ->
                raf.seek(offset)
                var index = offset / CHUNK_BYTES
                while (true) {
                    val frame = readFrame(input, CHUNK_BYTES + 64)
                    if (frame.isEmpty()) break
                    val plain = AesGcm.open(c2s, index, frame)
                        ?: error("数据帧校验失败")
                    raf.write(plain)
                    hash.update(plain)
                    offset += plain.size
                    index += 1
                    setState(TransferState(msgId, from, name, size, offset, "receiving"))
                }
            }

            val digest = Hashes.toHex(hash.digest())
            val ok = offset == size && digest == sha.lowercase()
            if (ok) {
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) error("无法落盘接收文件")
                markReceived(msgId, target)
            } else {
                if (digest != sha.lowercase()) part.delete()
                updateState(msgId) { it.copy(status = "failed", error = "文件校验失败") }
            }
            val ack = Json.MAPPER.createObjectNode().apply {
                put("ok", ok)
                if (!ok) put("error", if (offset != size) "文件不完整" else "sha256 不匹配")
            }
            writeFrame(output, AesGcm.seal(s2c, 0, Json.write(ack).toByteArray(Charsets.UTF_8)))
        }
    }

    private fun markReceived(msgId: String, file: File) {
        received.update { it + (msgId to file) }
        updateState(msgId) { it.copy(status = "received", done = file.length()) }
    }

    private fun setState(state: TransferState) = transfers.update { it + (state.msgId to state) }

    private fun updateState(msgId: String, block: (TransferState) -> TransferState) =
        transfers.update { map -> map[msgId]?.let { map + (msgId to block(it)) } ?: map }

    /** 收到的文件：按 msgId 归档，文件名只取 basename 并过滤路径分隔符。 */
    fun receivedFile(msgId: String, fileName: String?): File {
        val safe = sanitize(fileName ?: "file")
        return File(File(app.filesDir, "peer"), "${msgId}_$safe")
    }

    fun findReceived(msgId: String, fileName: String?): File? =
        receivedFile(msgId, fileName).takeIf { it.isFile }

    private fun shaOf(file: File): String = sha256Of(file)

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(CHUNK_BYTES)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return Hashes.toHex(digest.digest())
    }

    private fun sanitize(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = base.map { c -> if (c.isLetterOrDigit() || c in ".-_ ()[]") c else '_' }
            .joinToString("")
            .trim('.', ' ')
        return cleaned.take(100).ifBlank { "file" }
    }

    private fun localHosts(): List<String> {
        val v4 = ArrayList<String>()
        val v6 = ArrayList<String>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return emptyList()
        for (nic in Collections.list(interfaces)) {
            if (!runCatching { nic.isUp && !nic.isLoopback }.getOrDefault(false)) continue
            for (address in nic.inetAddresses) {
                if (address.isLoopbackAddress || address.isLinkLocalAddress || address.isMulticastAddress) continue
                val literal = address.hostAddress?.substringBefore('%') ?: continue
                when (address) {
                    is Inet4Address -> if (!v4.contains(literal)) v4.add(literal)
                    is Inet6Address -> if (!v6.contains(literal)) v6.add(literal)
                }
            }
        }
        return v4 + v6
    }

    companion object {
        const val MAGIC = "PBD1"
        private const val CHUNK_BYTES = 512 * 1024
        private const val MAX_HANDSHAKE_BYTES = 16 * 1024
        private const val MAX_ACK_BYTES = 4 * 1024
        private const val CONNECT_TIMEOUT_MILLIS = 5_000
        private const val HANDSHAKE_TIMEOUT_MILLIS = 15_000
        private const val DATA_TIMEOUT_MILLIS = 60_000
        private const val CLOCK_SKEW_MILLIS = 300_000L
        private val C2S_INFO = "pushbox-peer-c2s-v1".toByteArray(Charsets.UTF_8)
        private val S2C_INFO = "pushbox-peer-s2c-v1".toByteArray(Charsets.UTF_8)

        private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** 4 字节大端长度 + 负载；0 长度表示文件结束。 */
        private fun writeFrame(out: DataOutputStream, payload: ByteArray) {
            out.writeInt(payload.size)
            out.write(payload)
            out.flush()
        }

        private fun readFrame(input: DataInputStream, max: Int): ByteArray {
            val len = input.readInt()
            if (len < 0 || len > max) throw IOException("frame too large: $len")
            val out = ByteArray(len)
            input.readFully(out)
            return out
        }
    }
}

/** 直连握手的签名 canonical；Windows 侧 PeerCanonical 必须逐字节一致。 */
object PeerCanonical {
    fun hello(from: String, to: String, msgId: String, ts: Long, nonce: ByteArray,
        ephPub: ByteArray, fileName: String, fileSize: Long, sha256: String, offset: Long): ByteArray =
        ("pushbox-peer-hello-v1\n$from\n$to\n$msgId\n$ts\n${B64.enc(nonce)}\n${B64.enc(ephPub)}\n" +
            "$fileName\n$fileSize\n$sha256\n$offset").toByteArray(Charsets.UTF_8)

    fun accept(from: String, to: String, msgId: String, ts: Long, nonce: ByteArray,
        ephPub: ByteArray, offset: Long, sha256: String, complete: Boolean): ByteArray =
        ("pushbox-peer-accept-v1\n$from\n$to\n$msgId\n$ts\n${B64.enc(nonce)}\n${B64.enc(ephPub)}\n" +
            "$offset\n$sha256\n$complete").toByteArray(Charsets.UTF_8)
}

/**
 * 服务端只接受字面地址，客户端这次也不打算引入 DNS：
 * 组播/链路本地地址不适合跨设备，直接按「私网 v4 / 其余 v6」粗分即可。
 */
fun String.isPrivateHost(): Boolean {
    if (contains(':')) {
        val lower = lowercase()
        return lower.startsWith("fc") || lower.startsWith("fd") || lower.startsWith("fe8") ||
            lower.startsWith("fe9") || lower.startsWith("fea") || lower.startsWith("feb")
    }
    val parts = split('.')
    if (parts.size != 4) return false
    val a = parts[0].toIntOrNull() ?: return false
    val b = parts[1].toIntOrNull() ?: return false
    return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || a == 169
}
