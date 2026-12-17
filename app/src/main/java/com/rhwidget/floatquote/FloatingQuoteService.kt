package com.rhwidget.floatquote

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class FloatingQuoteService : Service() {

    companion object {
        const val ACTION_START = "com.rhwidget.floatquote.START"
        const val ACTION_STOP = "com.rhwidget.floatquote.STOP"
        const val ACTION_RELOAD_CFG = "com.rhwidget.floatquote.RELOAD_CFG"
        private const val CHANNEL_ID = "rh_float_quote_channel"
        private const val NOTIF_ID = 1001

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private lateinit var cfg: QuoteConfig
    private lateinit var windowManager: WindowManager
    private lateinit var layoutParams: WindowManager.LayoutParams
    private lateinit var rootView: View

    private lateinit var cardContainer: View
    private lateinit var ballContainer: View
    private lateinit var switcherContainer: View

    private lateinit var tvSymbol: TextView
    private lateinit var tvSession: TextView
    private lateinit var tvPrice: TextView
    private lateinit var tvChange: TextView
    private lateinit var tvSubInfo: TextView
    private lateinit var btnSwitch: TextView
    private lateinit var btnCollapse: TextView

    private lateinit var tvBallSymbol: TextView
    private lateinit var tvBallPrice: TextView

    private lateinit var etQuickSymbol: EditText
    private lateinit var btnQuickApply: TextView
    private lateinit var chipRow: LinearLayout

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadScheduledExecutor()
    private var pollFuture: ScheduledFuture<*>? = null
    private var lastQuote: QuoteData? = null
    private var lastError: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        cfg = QuoteConfig(this)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("正在显示 ${cfg.symbol}"))
        initOverlayView()
        isRunning = true
        schedulePolling(immediate = true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RELOAD_CFG -> {
                applyAppearanceFromConfig()
                schedulePolling(immediate = true)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        pollFuture?.cancel(true)
        executor.shutdownNow()
        if (::rootView.isInitialized && rootView.isAttachedToWindow) {
            windowManager.removeView(rootView)
        }
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingQuoteService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_rh)
            .setContentTitle("RH 股价悬浮窗")
            .setContentText(text)
            .setContentIntent(openApp)
            .addAction(0, "关闭", stopIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    private fun initOverlayView() {
        rootView = LayoutInflater.from(this).inflate(R.layout.layout_floating_widget, null)

        cardContainer = rootView.findViewById(R.id.cardContainer)
        ballContainer = rootView.findViewById(R.id.ballContainer)
        switcherContainer = rootView.findViewById(R.id.switcherContainer)

        tvSymbol = rootView.findViewById(R.id.tvSymbol)
        tvSession = rootView.findViewById(R.id.tvSession)
        tvPrice = rootView.findViewById(R.id.tvPrice)
        tvChange = rootView.findViewById(R.id.tvChange)
        tvSubInfo = rootView.findViewById(R.id.tvSubInfo)
        btnSwitch = rootView.findViewById(R.id.btnSwitch)
        btnCollapse = rootView.findViewById(R.id.btnCollapse)

        tvBallSymbol = rootView.findViewById(R.id.tvBallSymbol)
        tvBallPrice = rootView.findViewById(R.id.tvBallPrice)

        etQuickSymbol = rootView.findViewById(R.id.etQuickSymbol)
        btnQuickApply = rootView.findViewById(R.id.btnQuickApply)
        chipRow = rootView.findViewById(R.id.chipRow)

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = cfg.posX
            y = cfg.posY
        }

        setupDragAndClick(cardContainer)
        setupDragAndClick(ballContainer) {
            cfg.collapsedToBall = false
            updateModeVisibility()
        }

        btnCollapse.setOnClickListener {
            closeSwitcher()
            cfg.collapsedToBall = true
            updateModeVisibility()
        }

        btnSwitch.setOnClickListener {
            if (switcherContainer.visibility == View.VISIBLE) {
                closeSwitcher()
            } else {
                openSwitcher()
            }
        }

        tvSymbol.setOnClickListener {
            if (switcherContainer.visibility == View.VISIBLE) closeSwitcher() else openSwitcher()
        }

        btnQuickApply.setOnClickListener { applyQuickSymbol() }
        etQuickSymbol.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                applyQuickSymbol()
                true
            } else false
        }

        applyAppearanceFromConfig()
        windowManager.addView(rootView, layoutParams)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragAndClick(target: View, onClick: (() -> Unit)? = null) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        target.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = layoutParams.x
                    initY = layoutParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        moved = true
                        layoutParams.x = initX + dx
                        layoutParams.y = initY + dy
                        windowManager.updateViewLayout(rootView, layoutParams)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        cfg.posX = layoutParams.x
                        cfg.posY = layoutParams.y
                    } else {
                        onClick?.invoke()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun openSwitcher() {
        rebuildChips()
        etQuickSymbol.setText("")
        switcherContainer.visibility = View.VISIBLE
        layoutParams.flags = layoutParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        windowManager.updateViewLayout(rootView, layoutParams)
        etQuickSymbol.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(etQuickSymbol, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun closeSwitcher() {
        if (switcherContainer.visibility != View.VISIBLE) return
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(etQuickSymbol.windowToken, 0)
        switcherContainer.visibility = View.GONE
        layoutParams.flags = layoutParams.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        windowManager.updateViewLayout(rootView, layoutParams)
    }

    private fun applyQuickSymbol() {
        val raw = etQuickSymbol.text.toString().trim().uppercase()
        if (raw.isNotEmpty()) {
            switchToSymbol(raw)
        }
        closeSwitcher()
    }

    private fun switchToSymbol(sym: String) {
        cfg.symbol = sym
        cfg.addToWatchlist(sym)
        lastQuote = null
        lastError = null
        tvSymbol.text = sym
        tvBallSymbol.text = sym
        tvPrice.text = "--"
        tvBallPrice.text = "--"
        tvChange.text = "加载中..."
        schedulePolling(immediate = true)
    }

    private fun rebuildChips() {
        chipRow.removeAllViews()
        val padH = (8 * resources.displayMetrics.density).toInt()
        val padV = (4 * resources.displayMetrics.density).toInt()
        val marginEnd = (5 * resources.displayMetrics.density).toInt()

        for (sym in cfg.watchlist) {
            val tv = TextView(this).apply {
                text = sym
                textSize = 10.5f
                setTextColor(if (sym == cfg.symbol) Color.parseColor("#22C55E") else Color.parseColor("#CBD5E1"))
                setBackgroundResource(R.drawable.bg_chip)
                setPadding(padH, padV, padH, padV)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.marginEnd = marginEnd
                layoutParams = lp
                setOnClickListener {
                    switchToSymbol(sym)
                    closeSwitcher()
                }
            }
            chipRow.addView(tv)
        }
    }

    private fun applyAppearanceFromConfig() {
        rootView.alpha = cfg.alpha
        updateModeVisibility()
        renderQuote()
    }

    private fun updateModeVisibility() {
        if (cfg.collapsedToBall) {
            cardContainer.visibility = View.GONE
            ballContainer.visibility = View.VISIBLE
        } else {
            ballContainer.visibility = View.GONE
            cardContainer.visibility = View.VISIBLE
        }
    }

    private fun schedulePolling(immediate: Boolean) {
        pollFuture?.cancel(false)
        val interval = cfg.intervalSec.toLong()
        pollFuture = executor.scheduleAtFixedRate(
            { fetchOnce() },
            if (immediate) 0L else interval,
            interval,
            TimeUnit.SECONDS
        )
    }

    private fun fetchOnce() {
        val sym = cfg.symbol
        try {
            val data = QuoteFetcher.fetchQuote(sym)
            lastQuote = data
            lastError = null
            mainHandler.post {
                renderQuote()
                val nm = getSystemService(NotificationManager::class.java)
                val pStr = data.price?.let { String.format(Locale.US, "%.2f", it) } ?: "--"
                nm.notify(NOTIF_ID, buildNotification("${data.symbol}  $$pStr  (${data.session.label})"))
            }
        } catch (e: Exception) {
            lastError = e.message ?: "网络异常"
            mainHandler.post { renderQuote() }
        }
    }

    private fun renderQuote() {
        val sym = cfg.symbol
        tvSymbol.text = sym
        tvBallSymbol.text = sym

        val q = lastQuote
        if (q == null) {
            tvSession.text = MarketSessionUtil.currentSession().label
            tvPrice.text = "--"
            tvBallPrice.text = "--"
            tvChange.text = lastError ?: "加载中..."
            tvSubInfo.text = lastError ?: "正在连接 Robinhood..."
            return
        }

        tvSession.text = q.session.label

        val upColor = Color.parseColor(if (cfg.cnColors) "#EF4444" else "#22C55E")
        val downColor = Color.parseColor(if (cfg.cnColors) "#22C55E" else "#EF4444")
        val flatColor = Color.parseColor("#94A3B8")

        val priceStr = q.price?.let { String.format(Locale.US, "%.2f", it) } ?: "--"
        tvPrice.text = priceStr
        tvBallPrice.text = priceStr

        val chg = q.change
        val pct = q.changePct
        val accentColor = when {
            chg == null || abs(chg) < 1e-6 -> flatColor
            chg > 0 -> upColor
            else -> downColor
        }

        tvPrice.setTextColor(if (q.session == MarketSession.OVER) Color.parseColor("#C4B5FD") else Color.parseColor("#E8EDF3"))
        tvBallPrice.setTextColor(accentColor)
        tvChange.setTextColor(accentColor)

        tvChange.text = if (chg != null && pct != null) {
            val sign = if (chg > 0) "+" else ""
            String.format(Locale.US, "%s%.2f (%s%.2f%%)", sign, chg, sign, pct)
        } else {
            "--"
        }

        val timeStr = q.priceTimeEt?.format(MarketSessionUtil.TIME_FMT) ?: "--:--"
        val bidAsk = if (cfg.showBidAsk && q.bid != null && q.ask != null) {
            String.format(Locale.US, "B %.2f / A %.2f · ", q.bid, q.ask)
        } else ""
        val errSuffix = if (lastError != null) " · ⚠" else ""
        tvSubInfo.text = "$bidAsk${q.source} $timeStr$errSuffix"
    }
}
