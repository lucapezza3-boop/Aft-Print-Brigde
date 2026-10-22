package com.aftvisual.printbridge

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val inputServerUrl = findViewById<EditText>(R.id.inputServerUrl)
        val inputPrinterIp = findViewById<EditText>(R.id.inputPrinterIp)
        val inputPrinterPort = findViewById<EditText>(R.id.inputPrinterPort)
        val btnSave = findViewById<Button>(R.id.btnSave)
        val statusText = findViewById<TextView>(R.id.statusText)

        val prefs = getSharedPreferences("AFT_BRIDGE_CONFIG", Context.MODE_PRIVATE)

        // Caricamento configurazioni salvate o valori di default
        inputServerUrl.setText(prefs.getString("server_url", "https://menudelgiorno.online/ordini.php"))
        inputPrinterIp.setText(prefs.getString("printer_ip", "192.168.1.200"))
        inputPrinterPort.setText(prefs.getString("printer_port", "9100"))

        btnSave.setOnClickListener {
            val serverUrl = inputServerUrl.text.toString().trim()
            val printerIp = inputPrinterIp.text.toString().trim()
            val printerPort = inputPrinterPort.text.toString().trim()

            if (printerIp.isEmpty()) {
                Toast.makeText(this, "Inserisci l'IP della stampante", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            prefs.edit()
                .putString("server_url", serverUrl)
                .putString("printer_ip", printerIp)
                .putString("printer_port", printerPort)
                .apply()

            stopService(Intent(this, PrintService::class.java))
            startPrintService()

            statusText.text = "● Parametri salvati - Servizio attivo"
            Toast.makeText(this, "Configurazione salvata con successo", Toast.LENGTH_SHORT).show()
        }

        startPrintService()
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
