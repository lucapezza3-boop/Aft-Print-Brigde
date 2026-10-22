package com.aftvisual.printbridge

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val btnRestart = findViewById<Button>(R.id.btnRestart)
        val statusText = findViewById<TextView>(R.id.statusText)

        startPrintService()

        btnRestart.setOnClickListener {
            stopService(Intent(this, PrintService::class.java))
            startPrintService()
            statusText.text = "Servizio Riavviato"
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
