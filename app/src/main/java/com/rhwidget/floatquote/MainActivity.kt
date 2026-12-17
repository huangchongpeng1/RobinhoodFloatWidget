package com.rhwidget.floatquote

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var cfg: QuoteConfig
    private lateinit var tvPermStatus: TextView
    private lateinit var btnGrantPerm: Button
    private lateinit var etSymbol: EditText
    private lateinit var mainWatchlistRow: LinearLayout
    private lateinit var tvIntervalLabel: TextView
    private lateinit var seekInterval: SeekBar
    private lateinit var tvAlphaLabel: TextView
    private lateinit var seekAlpha: SeekBar
    private lateinit var switchCnColors: SwitchCompat
    private lateinit var switchBidAsk: SwitchCompat
    private lateinit var switchBallMode: SwitchCompat

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        cfg = QuoteConfig(this)

        tvPermStatus = findViewById(R.id.tvPermStatus)
        btnGrantPerm = findViewById(R.id.btnGrantPerm)
        etSymbol = findViewById(R.id.etSymbol)
        mainWatchlistRow = findViewById(R.id.mainWatchlistRow)
        tvIntervalLabel = findViewById(R.id.tvIntervalLabel)
        seekInterval = findViewById(R.id.seekInterval)
        tvAlphaLabel = findViewById(R.id.tvAlphaLabel)
        seekAlpha = findViewById(R.id.seekAlpha)
        switchCnColors = findViewById(R.id.switchCnColors)
        switchBidAsk = findViewById(R.id.switchBidAsk)
        switchBallMode = findViewById(R.id.switchBallMode)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
            }
        }

        btnGrantPerm.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnStartFloat).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "请先开启“显示在其他应用上层”权限", Toast.LENGTH_SHORT).show()
                btnGrantPerm.performClick()
                return@setOnClickListener
            }
            val intent = Intent(this, FloatingQuoteService::class.java).apply {
                action = FloatingQuoteService.ACTION_START
            }
            ContextCompat.startForegroundService(this, intent)
            Toast.makeText(this, "悬浮窗已启动，可切换到其他 App", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnStopFloat).setOnClickListener {
            val intent = Intent(this, FloatingQuoteService::class.java).apply {
                action = FloatingQuoteService.ACTION_STOP
            }
            startService(intent)
            Toast.makeText(this, "悬浮窗已关闭", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnApplySymbol).setOnClickListener {
            val sym = etSymbol.text.toString().trim().uppercase()
            if (sym.isEmpty()) return@setOnClickListener
            cfg.symbol = sym
            cfg.addToWatchlist(sym)
            refreshWatchlistChips()
            notifyServiceReload()
            Toast.makeText(this, "已切换到 $sym", Toast.LENGTH_SHORT).show()
        }

        etSymbol.setText(cfg.symbol)
        refreshWatchlistChips()

        seekInterval.progress = (cfg.intervalSec - 3).coerceIn(0, 27)
        tvIntervalLabel.text = "刷新间隔：${cfg.intervalSec} 秒"
        seekInterval.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val sec = progress + 3
                tvIntervalLabel.text = "刷新间隔：$sec 秒"
                if (fromUser) cfg.intervalSec = sec
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                notifyServiceReload()
            }
        })

        val alphaPct = (cfg.alpha * 100).toInt().coerceIn(40, 100)
        seekAlpha.progress = alphaPct - 40
        tvAlphaLabel.text = "悬浮窗透明度：$alphaPct%"
        seekAlpha.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = progress + 40
                tvAlphaLabel.text = "悬浮窗透明度：$pct%"
                if (fromUser) {
                    cfg.alpha = pct / 100f
                    notifyServiceReload()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        switchCnColors.isChecked = cfg.cnColors
        switchCnColors.setOnCheckedChangeListener { _, isChecked ->
            cfg.cnColors = isChecked
            notifyServiceReload()
        }

        switchBidAsk.isChecked = cfg.showBidAsk
        switchBidAsk.setOnCheckedChangeListener { _, isChecked ->
            cfg.showBidAsk = isChecked
            notifyServiceReload()
        }

        switchBallMode.isChecked = cfg.collapsedToBall
        switchBallMode.setOnCheckedChangeListener { _, isChecked ->
            cfg.collapsedToBall = isChecked
            notifyServiceReload()
        }
    }

    override fun onResume() {
        super.onResume()
        val granted = Settings.canDrawOverlays(this)
        if (granted) {
            tvPermStatus.text = "悬浮窗权限：已开启 ✓"
            tvPermStatus.setTextColor(Color.parseColor("#22C55E"))
            btnGrantPerm.text = "权限已就绪（点击可重新检查）"
        } else {
            tvPermStatus.text = "悬浮窗权限：未开启"
            tvPermStatus.setTextColor(Color.parseColor("#F59E0B"))
            btnGrantPerm.text = "前往开启“显示在其他应用上层”权限"
        }
    }

    private fun refreshWatchlistChips() {
        mainWatchlistRow.removeAllViews()
        val padH = (12 * resources.displayMetrics.density).toInt()
        val padV = (7 * resources.displayMetrics.density).toInt()
        val marginEnd = (8 * resources.displayMetrics.density).toInt()

        for (sym in cfg.watchlist) {
            val tv = TextView(this).apply {
                text = sym
                textSize = 13f
                setTextColor(if (sym == cfg.symbol) Color.parseColor("#22C55E") else Color.parseColor("#E8EDF3"))
                setBackgroundResource(R.drawable.bg_chip)
                setPadding(padH, padV, padH, padV)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.marginEnd = marginEnd
                layoutParams = lp
                setOnClickListener {
                    etSymbol.setText(sym)
                    cfg.symbol = sym
                    refreshWatchlistChips()
                    notifyServiceReload()
                    Toast.makeText(this@MainActivity, "已切换到 $sym", Toast.LENGTH_SHORT).show()
                }
            }
            mainWatchlistRow.addView(tv)
        }
    }

    private fun notifyServiceReload() {
        if (FloatingQuoteService.isRunning) {
            val intent = Intent(this, FloatingQuoteService::class.java).apply {
                action = FloatingQuoteService.ACTION_RELOAD_CFG
            }
            startService(intent)
        }
    }
}
