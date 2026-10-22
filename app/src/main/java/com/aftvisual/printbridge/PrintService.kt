package com.aftvisual.printbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

class PrintService : Service() {

    private val CHANNEL_ID = "AFT_PRINT_CHANNEL"
    @Volatile private var isRunning = false
    private val printedIds = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    // Comandi ESC/POS
    private val ESC = 0x1B.toByte()
    private val GS = 0x1D.toByte()

    private val CMD_INIT = byteArrayOf(ESC, 0x40)
    private val CMD_CP858 = byteArrayOf(ESC, 0x74, 0x13)
    private val CMD_UPSIDE_DOWN_ON = byteArrayOf(ESC, 0x7B, 0x01)
    private val CMD_UPSIDE_DOWN_OFF = byteArrayOf(ESC, 0x7B, 0x00)

    private val CMD_BOLD_ON = byteArrayOf(ESC, 0x45, 0x01)
    private val CMD_BOLD_OFF = byteArrayOf(ESC, 0x45, 0x00)
    private val CMD_ALIGN_C = byteArrayOf(ESC, 0x61, 0x01)
    private val CMD_ALIGN_L = byteArrayOf(ESC, 0x61, 0x00)

    private val CMD_SIZE_NORM = byteArrayOf(GS, 0x21, 0x00)
    private val CMD_SIZE_LARGE = byteArrayOf(GS, 0x21, 0x11)
    private val CMD_SIZE_XLARGE = byteArrayOf(GS, 0x21, 0x22)

    private val CMD_CUT = byteArrayOf(0x0A, 0x0A, 0x0A, 0x0A, GS, 0x56, 0x42, 0x00)

    private val cp858Charset = try {
        Charset.forName("Cp858")
    } catch (e: Exception) {
        try {
            Charset.forName("Cp850")
        } catch (e2: Exception) {
            Charsets.ISO_8859_1
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("AFT Print Bridge")
            .setContentText("Servizio di stampa comande in esecuzione")
            .setSmallIcon(android.R.drawable.ic_menu_agenda)
            .build()
        startForeground(101, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isRunning) {
            isRunning = true
            startPollingLoop()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startPollingLoop() {
        thread(start = true, name = "AFTBridgePollingThread") {
            while (isRunning) {
                try {
                    checkOrders()
                } catch (_: Exception) {}
                try {
                    Thread.sleep(2000)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
    }

    private fun checkOrders() {
        val prefs = getSharedPreferences("AFT_BRIDGE_CONFIG", Context.MODE_PRIVATE)
        val serverUrl = prefs.getString("server_url", "")?.trim() ?: ""
        if (serverUrl.isEmpty()) return

        val barIp = prefs.getString("bar_ip", "")?.trim() ?: ""
        val barPort = prefs.getString("bar_port", "9100")?.toIntOrNull() ?: 9100

        val kitchenIp = prefs.getString("kitchen_ip", "")?.trim() ?: ""
        val kitchenPort = prefs.getString("kitchen_port", "9100")?.toIntOrNull() ?: 9100

        val pizzaIp = prefs.getString("pizza_ip", "")?.trim() ?: ""
        val pizzaPort = prefs.getString("pizza_port", "9100")?.toIntOrNull() ?: 9100

        // Estrazione parametro ristorante da query (?r=demo)
        val ristoranteParam = try {
            val uri = Uri.parse(serverUrl)
            uri.getQueryParameter("r") ?: "demo"
        } catch (e: Exception) {
            "demo"
        }

        val jsonString = httpGet(serverUrl) ?: return
        val root = JSONObject(jsonString)
        val ordini = root.optJSONArray("ordini") ?: return

        for (i in 0 until ordini.length()) {
            val o = ordini.optJSONObject(i) ?: continue
            val fid = o.optString("id", "")
            if (fid.isEmpty() || printedIds.contains(fid)) continue

            val items = o.optJSONArray("items") ?: continue
            val cItems = mutableListOf<JSONObject>()
            val bItems = mutableListOf<JSONObject>()
            val pItems = mutableListOf<JSONObject>()

            for (j in 0 until items.length()) {
                val itm = items.optJSONObject(j) ?: continue
                when (itm.optString("tipo", "").lowercase(Locale.ROOT)) {
                    "cucina" -> cItems.add(itm)
                    "bar" -> bItems.add(itm)
                    "pizzeria", "pizza" -> {
                        if (pizzaIp.isNotEmpty()) pItems.add(itm) else cItems.add(itm)
                    }
                }
            }

            var ok = true

            if (cItems.isNotEmpty()) {
                if (kitchenIp.isEmpty() || !sendPayload(kitchenIp, kitchenPort, buildTicket("Cucina", o, cItems))) {
                    ok = false
                }
            }

            if (bItems.isNotEmpty()) {
                if (barIp.isEmpty() || !sendPayload(barIp, barPort, buildTicket("Bar", o, bItems))) {
                    ok = false
                }
            }

            if (pItems.isNotEmpty()) {
                if (pizzaIp.isEmpty() || !sendPayload(pizzaIp, pizzaPort, buildTicket("Pizzeria", o, pItems))) {
                    ok = false
                }
            }

            if (ok) {
                printedIds.add(fid)
                confirmOrder(ristoranteParam, fid)
            }
        }
    }

    private fun buildTicket(rep: String, ordData: JSONObject, items: List<JSONObject>): ByteArray {
        val out = ByteArrayOutputStream()

        out.write(CMD_INIT)
        out.write(CMD_CP858)
        out.write(CMD_UPSIDE_DOWN_ON)

        // 1. Fondo scontrino
        out.write(CMD_ALIGN_L)
        out.write(CMD_SIZE_NORM)
        out.write(CMD_BOLD_OFF)
        out.write("================================\n".toByteArray(cp858Charset))

        // 2. Note generali
        val noteGen = ordData.optString("note", "").trim()
        if (noteGen.isNotEmpty()) {
            val righeGen = wrapText("NOTE GENERALI: $noteGen", 30).reversed()
            out.write(CMD_SIZE_NORM)
            out.write(CMD_BOLD_ON)
            for (r in righeGen) {
                out.write("$r\n".toByteArray(cp858Charset))
            }
            out.write(CMD_SIZE_NORM)
            out.write(CMD_BOLD_OFF)
            out.write("--------------------------------\n".toByteArray(cp858Charset))
        }

        // 3. Piatti / Bevande (ordine inverso per Upside-Down)
        for (itm in items.reversed()) {
            val qta = itm.optInt("qta", 1)
            val nome = itm.optString("nome", "")
            val notaItem = itm.optString("nota", "").trim()

            if (notaItem.isNotEmpty()) {
                out.write(CMD_SIZE_NORM)
                out.write(CMD_BOLD_ON)
                val righeNota = wrapText(">> $notaItem <<", 28).reversed()
                for (r in righeNota) {
                    out.write("   $r\n".toByteArray(cp858Charset))
                }
            }

            out.write(CMD_SIZE_LARGE)
            out.write(CMD_BOLD_ON)
            out.write("${qta}x  $nome\n\n".toByteArray(cp858Charset))
        }

        // 4. Coperti e Ora
        out.write(CMD_SIZE_NORM)
        out.write(CMD_BOLD_OFF)
        out.write("================================\n".toByteArray(cp858Charset))
        val coperti = ordData.optString("coperti", "1")
        val ora = ordData.optString("ora", SimpleDateFormat("HH:mm:ss", Locale.ITALY).format(Date()))
        out.write("Coperti: $coperti  -  Ore: $ora\n".toByteArray(cp858Charset))

        // 5. Tavolo
        val tavRaw = ordData.optString("tavolo", "?")
        val isAgg = tavRaw.contains("(AGGIUNTA)")
        val isRist = tavRaw.contains("(RISTAMPA)")
        val tavClean = tavRaw.replace("(AGGIUNTA)", "").replace("(RISTAMPA)", "").trim()

        if (isAgg) {
            out.write(CMD_SIZE_LARGE)
            out.write(CMD_BOLD_ON)
            out.write("(AGGIUNTA)\n".toByteArray(cp858Charset))
        } else if (isRist) {
            out.write(CMD_SIZE_LARGE)
            out.write(CMD_BOLD_ON)
            out.write("(RISTAMPA)\n".toByteArray(cp858Charset))
        }

        out.write(CMD_SIZE_XLARGE)
        out.write(CMD_BOLD_ON)
        out.write("TAVOLO: $tavClean\n".toByteArray(cp858Charset))
        out.write(CMD_SIZE_NORM)
        out.write(CMD_BOLD_OFF)
        out.write("================================\n".toByteArray(cp858Charset))

        // 6. Intestazione reparto
        out.write(CMD_ALIGN_C)
        out.write(CMD_SIZE_LARGE)
        out.write(CMD_BOLD_ON)
        out.write("*** ${rep.uppercase(Locale.ROOT)} ***\n".toByteArray(cp858Charset))

        out.write(CMD_UPSIDE_DOWN_OFF)
        out.write(CMD_CUT)

        return out.toByteArray()
    }

    private fun sendPayload(ip: String, port: Int, payload: ByteArray): Boolean {
        return try {
            val socket = Socket()
            socket.connect(InetSocketAddress(ip, port), 4000)
            val out = socket.getOutputStream()
            out.write(payload)
            out.flush()
            socket.close()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun httpGet(urlStr: String): String? {
        return try {
            val url = URL(urlStr)
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            conn.setRequestProperty("User-Agent", "Bridge/1.0")
            if (conn.responseCode == 200) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private fun confirmOrder(ristorante: String, orderId: String) {
        thread {
            try {
                val url = URL("https://menudelgiorno.online/api/conferma_ordine.php")
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 5000
                conn.readTimeout = 5000

                val postData = "r=" + URLEncoder.encode(ristorante, "UTF-8") +
                        "&id=" + URLEncoder.encode(orderId, "UTF-8")
                val bytes = postData.toByteArray(Charsets.UTF_8)
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")

                conn.outputStream.use { it.write(bytes) }
                conn.responseCode
            } catch (_: Exception) {}
        }
    }

    private fun wrapText(text: String, width: Int): List<String> {
        val lines = mutableListOf<String>()
        val words = text.split(" ")
        var current = StringBuilder()
        for (w in words) {
            if (current.length + w.length + 1 > width) {
                if (current.isNotEmpty()) {
                    lines.add(current.toString())
                    current = StringBuilder()
                }
            }
            if (current.isNotEmpty()) current.append(" ")
            current.append(w)
        }
        if (current.isNotEmpty()) lines.add(current.toString())
        return lines
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Print Bridge Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }
}
