package com.riyadm.syncpipit.sync.device

import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SyncException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

internal object WakeOnLan {
    private const val REPEATS = 3

    /** Six bytes of FF, then the hardware address sixteen times. */
    fun packet(macAddress: String): ByteArray {
        val hex = macAddress.filter { it.isLetterOrDigit() }
        require(hex.length == 12 && hex.all { it.digitToIntOrNull(16) != null }) { "Not a hardware address: $macAddress" }
        val mac = ByteArray(6) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        return ByteArray(6) { -1 } + ByteArray(16 * 6) { mac[it % 6] }
    }

    suspend fun send(macAddress: String, broadcastAddress: String, port: Int) = withContext(Dispatchers.IO) {
        try {
            val data = packet(macAddress)
            val target = InetAddress.getByName(broadcastAddress.ifBlank { "255.255.255.255" })
            DatagramSocket().use { socket ->
                socket.broadcast = true
                // UDP on Wi-Fi gets lost now and then.
                repeat(REPEATS) {
                    if (it > 0) delay(100)
                    socket.send(DatagramPacket(data, data.size, target, port))
                }
            }
        } catch (e: IllegalArgumentException) {
            throw SyncException(ErrorKind.INVALID_NAME, e.message.orEmpty(), e)
        } catch (e: IOException) {
            throw SyncException(ErrorKind.NO_NETWORK, "Wake-on-LAN packet not sent: ${e.message}", e)
        } catch (e: SecurityException) {
            throw SyncException(ErrorKind.ACCESS_DENIED, "Wake-on-LAN packet not sent: ${e.message}", e)
        }
    }
}
