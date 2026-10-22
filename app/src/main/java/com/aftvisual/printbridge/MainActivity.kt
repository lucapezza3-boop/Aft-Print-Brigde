package com.aftvisual.printbridge

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val inputServerUrl = findViewById<EditText>(R.id.inputServerUrl)
        val inputBarIp = findViewById<EditText>(R.id.inputBarIp)
        val inputBarPort = findViewById<EditText>(R.id.inputBarPort)
        val inputKitchenIp = findViewById<EditText>(R.id.inputKitchenIp)
        val inputKitchenPort = findViewById<EditText>(R.id.inputKitchenPort)
        val inputPizzaIp = findViewById<EditText>(R.id.inputPizzaIp)
        val inputPizzaPort = findViewById<EditText>(R.id.inputPizzaPort)

        val btnTestBar = findViewById<Button>(R.id.btnTestBar)
        val btnTestKitchen = findViewById<Button>(R.id.btnTestKitchen)
        val btnTestPizza = findViewById<Button>(R.id.btnTestPizza)
        val btnSave = findViewById<Button>(R.id.btnSave)
        val statusText = findViewById<TextView>(R.id.statusText)

        val prefs = getSharedPreferences("AFT_BRIDGE_CONFIG", Context.MODE_PRIVATE)

        // Caricamento configurazioni salvate
        inputServerUrl.setText(prefs.getString("server_url", "https://menudelgiorno.online/ordini.php"))
        inputBarIp.setText(prefs.getString("bar_ip", "192.168.1.200"))
        inputBarPort.setText(prefs.getString("bar_port", "9100"))
        inputKitchenIp.setText(prefs.getString("kitchen_ip", "192.168.1.201"))
        inputKitchenPort.setText(prefs.getString("kitchen_port", "9100"))
        inputPizzaIp.setText(prefs.getString("pizza_ip", ""))
        inputPizzaPort.setText(prefs.getString("pizza_port", "9100"))

        btnTestBar.setOnClickListener {
            val ip = inputBarIp.text.toString().trim()
            val port = inputBarPort.text.toString().trim().toIntOrNull() ?: 9100
            sendTestPrint(ip, port, "BAR")
        }

        btnTestKitchen.setOnClickListener {
            val ip = inputKitchenIp.text.toString().trim()
            val port = inputKitchenPort.text.toString().trim().toIntOrNull() ?: 9100
            sendTestPrint(ip, port, "CUCINA")
        }

        btnTestPizza.setOnClickListener {
            val ip = inputPizzaIp.text.toString().trim()
            val port = inputPizzaPort.text.toString().trim().toIntOrNull() ?: 9100
            if (ip.isEmpty()) {
                Toast.makeText(this, "Inserisci prima l'IP della stampante Pizzeria", Toast.LENGTH_SHORT).show()
            } else {
                sendTestPrint(ip, port, "PIZZERIA")
            }
        }

        btnSave.setOnClickListener {
            prefs.edit()
                .putString("server_url", inputServerUrl.text.toString().trim())
                .putString("bar_ip", inputBarIp.text.toString().trim())
                .putString("bar_port", inputBarPort.text.toString().trim())
                .putString("kitchen_ip", inputKitchenIp.text.toString().trim())
                .putString("kitchen_port", inputKitchenPort.text.toString().trim())
                .putString("pizza_ip", inputPizzaIp.text.toString().trim())
                .putString("pizza_port", inputPizzaPort.text.toString().trim())
                .apply()

            stopService(Intent(this, PrintService::class.java))
            startPrintService()

            statusText.text = "● Parametri salvati - Servizio attivo"
            Toast.makeText(this, "Configurazione salvata con successo", Toast.LENGTH_SHORT).show()
        }

        startPrintService()
    }

    private fun sendTestPrint(ip: String, port: Int, department: String) {
        if (ip.isEmpty()) {
            Toast.makeText(this, "Indirizzo IP mancante per $department", Toast.LENGTH_SHORT).show()
            return
        }

        thread {
            try {
                val socket = Socket()
                socket.connect(InetSocketAddress(ip, port), 2500)
                val out: OutputStream = socket.getOutputStream()

                val time = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.ITALY).format(Date())

                val escInit = byteArrayOf(0x1B, 0x40)
                val escAlign = byteArrayOf(0x1B, 0x61, 0x01)
                val escBold = byteArrayOf(0x1B, 0x45, 0x01)
                val escNormal = byteArrayOf(0x1B, 0x45, 0x00)
                val escCut = byteArrayOf(0x1D, 0x56, 0x41, 0x10)

                out.write(escInit)
                out.write(escAlign)
                out.write(escBold)
                out.write("================================\n".toByteArray(Charsets.ISO_8859_1))
                out.write("       AFT PRINT BRIDGE\n".toByteArray(Charsets.ISO_8859_1))
                out.write("         TEST STAMPA\n".toByteArray(Charsets.ISO_8859_1))
                out.write("================================\n".toByteArray(Charsets.ISO_8859_1))
                out.write(escNormal)
                out.write("Reparto: $department\n".toByteArray(Charsets.ISO_8859_1))
                out.write("Data: $time\n".toByteArray(Charsets.ISO_8859_1))
                out.write("Connessione: OK (Porta $port)\n".toByteArray(Charsets.ISO_8859_1))
                out.write("--------------------------------\n\n\n".toByteArray(Charsets.ISO_8859_1))
                out.write(escCut)
                out.flush()
                socket.close()

                mainHandler.post {
                    Toast.makeText(this, "Test $department riuscito!", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                mainHandler.post {
                    Toast.makeText(this, "Errore $department: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun startPrintService() {
        val serviceIntent = Intent(this, PrintService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
    }
}
