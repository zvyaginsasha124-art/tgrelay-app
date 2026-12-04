com.tgrelay.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BridgeService : Service() {
    @Volatile private var server: ServerSocket? = null
    private val http = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        val host = prefs.getString("host", "") ?: ""
        val token = prefs.getString("token", "") ?: ""
        showNotification()
        if (server == null && host.isNotEmpty() && token.isNotEmpty()) {
            Thread {
                try {
                    val ss = ServerSocket()
                    ss.reuseAddress = true
                    ss.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 1080))
                    server = ss
                    while (!ss.isClosed) {
                        val s = ss.accept()
                        Thread { handle(s, host, token) }.start()
                    }
                } catch (e: Exception) {
                    server = null
                }
            }.start()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        try { server?.close() } catch (e: Exception) {}
        server = null
        super.onDestroy()
    }

    private fun showNotification() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val n: Notification
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel("bridge", "Мост", NotificationManager.IMPORTANCE_LOW))
            n = Notification.Builder(this, "bridge")
                .setContentTitle("TG Relay работает")
                .setContentText("SOCKS5 на 127.0.0.1:1080")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .build()
        } else {
            @Suppress("DEPRECATION")
            n = Notification.Builder(this)
                .setContentTitle("TG Relay работает")
                .setContentText("SOCKS5 на 127.0.0.1:1080")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .build()
        }
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
    }

    private fun readN(i: InputStream, n: Int): ByteArray {
        val b = ByteArray(n)
        var o = 0
        while (o < n) {
            val r = i.read(b, o, n - o)
            if (r < 0) throw IOException("eof")
            o += r
        }
        return b
    }

    private fun closeQuiet(s: Socket) {
        try { s.close() } catch (e: Exception) {}
    }

    private fun handle(s: Socket, host: String, token: String) {
        var ws: WebSocket? = null
        try {
            s.tcpNoDelay = true
            val inp = s.getInputStream()
            val out = s.getOutputStream()
            val lock = Any()

            val hello = readN(inp, 2)
            readN(inp, hello[1].toInt() and 0xff)
            out.write(byteArrayOf(5, 0))
            out.flush()

            val req = readN(inp, 4)
            val atyp = req[3].toInt()
            var addr = ""
            when (atyp) {
                1 -> addr = InetAddress.getByAddress(readN(inp, 4)).hostAddress ?: ""
                3 -> {
                    val l = readN(inp, 1)[0].toInt() and 0xff
                    readN(inp, l)
                }
                4 -> readN(inp, 16)
            }
            val pb = readN(inp, 2)
            val port = ((pb[0].toInt() and 0xff) shl 8) or (pb[1].toInt() and 0xff)

            if (req[1].toInt() != 1 || atyp != 1 || addr.isEmpty()) {
                out.write(byteArrayOf(5, 8, 0, 1, 0, 0, 0, 0, 0, 0))
                out.flush()
                return
            }

            val url = "https://$host/?t=${Uri.encode(token)}&h=$addr&p=$port"
            val opened = CountDownLatch(1)
            @Volatile var ok = false

            ws = http.newWebSocket(Request.Builder().url(url).build(),
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        ok = true
                        opened.countDown()
                    }
                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        try {
                            synchronized(lock) {
                                out.write(bytes.toByteArray())
                                out.flush()
                            }
                        } catch (e: Exception) {
                            closeQuiet(s)
                        }
                    }
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(1000, null)
                        closeQuiet(s)
                    }
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        closeQuiet(s)
                    }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        opened.countDown()
                        closeQuiet(s)
                    }
                })

            if (!opened.await(10, TimeUnit.SECONDS) || !ok) {
                synchronized(lock) {
                    out.write(byteArrayOf(5, 4, 0, 1, 0, 0, 0, 0, 0, 0))
                    out.flush()
                }
                return
            }
            synchronized(lock) {
                out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
                out.flush()
            }

            val buf = ByteArray(16384)
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                ws.send(buf.toByteString(0, n))
            }
        } catch (e: Exception) {
        } finally {
            try { ws?.close(1000, null) } catch (e: Exception) {}
            closeQuiet(s)
        }
    }
}
