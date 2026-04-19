package com.stokmatik.solotest

import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.Query
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

class MainActivity : AppCompatActivity() {

    private lateinit var gameEngine: GameEngine
    private lateinit var tvMoveCount: TextView
    private lateinit var tvGameTime: TextView
    private lateinit var gameGrid: GridLayout
    private lateinit var boardContainer: FrameLayout
    private val cellViews = mutableListOf<View>()
    private var selectedPosition: Int? = null
    private lateinit var sharedPreferences: SharedPreferences
    private var gameStartTime: Long = 0
    private var playerName: String = ""
    private var firebaseDatabase: FirebaseDatabase? = null
    private var leaderboardRef: DatabaseReference? = null
    private var firebaseAuth: FirebaseAuth? = null

    private var lastLeaderboardWriteAt: Long = 0L

    private var isGameStarted = false
    private val gameTimeHandler = Handler(Looper.getMainLooper())
    private var gameTimeRunnable: Runnable? = null
    private var currentGameTimeSeconds = 0

    private val hintHandler = Handler(Looper.getMainLooper())
    private var hintRunnable: Runnable? = null

    private var perfectScorePlayer: MediaPlayer? = null
    private var zeroScorePlayer: MediaPlayer? = null
    private var soundEnabled: Boolean = true
    private var soundButton: ImageButton? = null

    private var cellSizePx: Int = 0
    private var pegDrawableSize: Int = 0

    data class GameRecord(
        val remainingPegs: Int,
        val score: Int,
        val moves: Int,
        val date: String
    )

    data class LeaderRecord(
        val playerName: String,
        val remainingPegs: Int,
        val score: Int,
        val moves: Int,
        val gameTimeSeconds: Int,
        val date: String
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        sharedPreferences = getSharedPreferences("SoloTestHistory", MODE_PRIVATE)
        soundEnabled = sharedPreferences.getBoolean("sound_enabled", true)
        loadPlayerName()

        try {
            FirebaseDatabase.getInstance().setPersistenceEnabled(true)
        } catch (_: Exception) {
        }

        try {
            firebaseDatabase = FirebaseDatabase.getInstance()
            leaderboardRef = firebaseDatabase?.getReference("leaderboard")
            firebaseAuth = FirebaseAuth.getInstance()
            if (firebaseAuth?.currentUser == null) {
                firebaseAuth?.signInAnonymously()?.addOnFailureListener { err ->
                    Log.e(TAG, "Anonymous sign-in failed", err)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Firebase init failed", e)
            Toast.makeText(this, R.string.toast_firebase_error, Toast.LENGTH_SHORT).show()
        }

        initializeSoundFiles()
        setupLayout()
        setupGame()

        if (!sharedPreferences.getBoolean("tutorial_shown", false)) {
            showTutorialDialog(firstLaunch = true)
        } else if (sharedPreferences.getString("player_name", null).isNullOrBlank()) {
            showChangeNameDialog(firstLaunch = true)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
    }

    override fun onStop() {
        super.onStop()
        perfectScorePlayer?.takeIf { it.isPlaying }?.pause()
        zeroScorePlayer?.takeIf { it.isPlaying }?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        perfectScorePlayer?.release()
        zeroScorePlayer?.release()
        perfectScorePlayer = null
        zeroScorePlayer = null
        stopGameTimer()
        hintRunnable?.let { hintHandler.removeCallbacks(it) }
    }

    private fun initializeSoundFiles() {
        try {
            val perfectId = resources.getIdentifier("perfect_score", "raw", packageName)
            if (perfectId != 0) perfectScorePlayer = MediaPlayer.create(this, perfectId)
            val zeroId = resources.getIdentifier("zero_score", "raw", packageName)
            if (zeroId != 0) zeroScorePlayer = MediaPlayer.create(this, zeroId)
        } catch (e: Exception) {
            Log.e(TAG, "Sound init failed", e)
        }
    }

    private fun startGameTimer() {
        if (!isGameStarted) {
            isGameStarted = true
            gameStartTime = System.currentTimeMillis()
            currentGameTimeSeconds = 0
            startTimeUpdate()
        }
    }

    private fun startTimeUpdate() {
        gameTimeRunnable = object : Runnable {
            override fun run() {
                if (isGameStarted) {
                    currentGameTimeSeconds = ((System.currentTimeMillis() - gameStartTime) / 1000).toInt()
                    updateTimeDisplay()
                    gameTimeHandler.postDelayed(this, 1000)
                }
            }
        }
        gameTimeHandler.post(gameTimeRunnable!!)
    }

    private fun updateTimeDisplay() {
        tvGameTime.text = getString(R.string.label_time, formatTime(currentGameTimeSeconds))
    }

    private fun formatTime(totalSeconds: Int): String {
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
    }

    private fun stopGameTimer() {
        isGameStarted = false
        gameTimeRunnable?.let { gameTimeHandler.removeCallbacks(it) }
    }

    private fun loadPlayerName() {
        playerName = sharedPreferences.getString("player_name", "") ?: ""
        if (playerName.isEmpty()) {
            playerName = "Misafir-${(1000..9999).random()}"
        }
    }

    private fun setupLayout() {
        val displayMetrics = resources.displayMetrics
        val screenWidth = displayMetrics.widthPixels

        val mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.board_background))
            fitsSystemWindows = false
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }

        val title = TextView(this).apply {
            text = getString(R.string.title_main)
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(color(R.color.text_on_dark))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        soundButton = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_lock_silent_mode_off)
            setColorFilter(color(R.color.text_on_dark))
            background = RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.WHITE and 0x40FFFFFF.toInt()),
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                },
                null
            )
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setOnClickListener { toggleSound() }
        }
        updateSoundButton()

        headerRow.addView(title)
        headerRow.addView(soundButton)
        mainLayout.addView(headerRow)

        val statusLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(16), 0, dp(16), dp(12))
        }

        tvMoveCount = TextView(this).apply {
            text = getString(R.string.label_moves, 0)
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.text_on_dark))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            typeface = Typeface.MONOSPACE
        }

        tvGameTime = TextView(this).apply {
            text = getString(R.string.label_time_pending)
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.text_on_dark))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            typeface = Typeface.MONOSPACE
        }

        statusLayout.addView(tvMoveCount)
        statusLayout.addView(tvGameTime)
        mainLayout.addView(statusLayout)

        val centerLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }

        val boardSize = min(screenWidth, (resources.displayMetrics.heightPixels * 0.55).toInt())
            .coerceAtLeast(dp(280))
            .let { (it * 0.92).toInt() }

        boardContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(boardSize, boardSize).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            background = createCircularBackground()
        }

        gameGrid = GridLayout(this).apply {
            rowCount = GameEngine.BOARD_SIZE
            columnCount = GameEngine.BOARD_SIZE
            val pad = boardSize / 12
            setPadding(pad, pad, pad, pad)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        boardContainer.addView(gameGrid)
        centerLayout.addView(boardContainer)
        mainLayout.addView(centerLayout)

        // Oyun aksiyonları (birincil)
        val primaryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(12), dp(8), dp(4))
        }
        primaryRow.addView(makeActionButton(getString(R.string.btn_restart), R.color.button_danger) { confirmRestart() })
        primaryRow.addView(makeActionButton(getString(R.string.btn_undo), R.color.button_warning) { undoMove() })
        primaryRow.addView(makeActionButton(getString(R.string.btn_hint), R.color.button_success) { showHint() })
        mainLayout.addView(primaryRow)

        // Meta aksiyonlar (ikincil)
        val secondaryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(8), dp(12))
        }
        secondaryRow.addView(makeActionButton(getString(R.string.btn_history), R.color.button_accent) { showHistoryDialog() })
        secondaryRow.addView(makeActionButton(getString(R.string.btn_leaderboard), R.color.button_highlight) { showLeaderboard() })
        secondaryRow.addView(makeActionButton(getString(R.string.btn_name), R.color.button_info) { showChangeNameDialog(firstLaunch = false) })
        mainLayout.addView(secondaryRow)

        setContentView(mainLayout)

        ViewCompat.setOnApplyWindowInsetsListener(mainLayout) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun makeActionButton(label: String, colorRes: Int, action: () -> Unit): Button {
        return Button(this).apply {
            text = label
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                action()
            }
            background = createButtonBackground(color(colorRes))
            setTextColor(color(R.color.text_on_dark))
            minimumHeight = dp(48)
            minimumWidth = dp(88)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            isAllCaps = false
            contentDescription = label
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(6), 0, dp(6), 0) }
        }
    }

    private fun createCircularBackground(): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            colors = intArrayOf(
                color(R.color.board_surface_light),
                color(R.color.board_surface_dark)
            )
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = dp(200).toFloat()
            setStroke(dp(3), color(R.color.board_stroke))
        }
    }

    private fun createButtonBackground(solidColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(solidColor)
            cornerRadius = dp(10).toFloat()
        }
    }

    private fun createCellBackground(type: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            when (type) {
                "empty" -> {
                    setColor(color(R.color.cell_empty_fill))
                    setStroke(dp(2), color(R.color.cell_empty_stroke))
                }
                "peg" -> {
                    colors = intArrayOf(
                        color(R.color.cell_peg_light),
                        color(R.color.cell_peg_dark)
                    )
                    gradientType = GradientDrawable.RADIAL_GRADIENT
                    gradientRadius = max(pegDrawableSize / 2f, dp(12).toFloat())
                    setStroke(dp(2), color(R.color.cell_peg_stroke))
                }
                "selected" -> {
                    colors = intArrayOf(
                        color(R.color.cell_selected_light),
                        color(R.color.cell_selected_dark)
                    )
                    gradientType = GradientDrawable.RADIAL_GRADIENT
                    gradientRadius = max(pegDrawableSize / 2f, dp(12).toFloat())
                    setStroke(dp(3), color(R.color.cell_selected_stroke))
                }
                "valid_move" -> {
                    setColor(color(R.color.cell_valid_move_fill))
                    setStroke(dp(2), color(R.color.cell_valid_move_stroke))
                }
                "hint_source" -> {
                    colors = intArrayOf(
                        color(R.color.cell_hint_source_light),
                        color(R.color.cell_hint_source_dark)
                    )
                    gradientType = GradientDrawable.RADIAL_GRADIENT
                    gradientRadius = max(pegDrawableSize / 2f, dp(12).toFloat())
                    setStroke(dp(3), color(R.color.cell_hint_source_stroke))
                }
                "hint_target" -> {
                    setColor(color(R.color.cell_hint_target_fill))
                    setStroke(dp(3), color(R.color.cell_hint_target_stroke))
                }
            }
        }
    }

    private fun setupGame() {
        gameEngine = GameEngine()
        boardContainer.post { createGameBoard() }
        updateUI()
        isGameStarted = false
        currentGameTimeSeconds = 0
        tvGameTime.text = getString(R.string.label_time_pending)
    }

    private fun createGameBoard() {
        gameGrid.removeAllViews()
        cellViews.clear()

        val innerWidth = gameGrid.width - gameGrid.paddingLeft - gameGrid.paddingRight
        if (innerWidth <= 0) {
            gameGrid.post { createGameBoard() }
            return
        }
        cellSizePx = innerWidth / GameEngine.BOARD_SIZE
        val margin = (cellSizePx * 0.08f).toInt().coerceAtLeast(dp(2))
        pegDrawableSize = cellSizePx - margin * 2

        for (position in 0 until GameEngine.TOTAL_CELLS) {
            val row = position / GameEngine.BOARD_SIZE
            val col = position % GameEngine.BOARD_SIZE
            val cellType = gameEngine.getBoard()[row][col]

            val cellView = View(this).apply {
                layoutParams = GridLayout.LayoutParams().apply {
                    width = cellSizePx - margin * 2
                    height = cellSizePx - margin * 2
                    setMargins(margin, margin, margin, margin)
                }
                when (cellType) {
                    CellType.INVALID -> visibility = View.INVISIBLE
                    CellType.EMPTY -> {
                        background = createCellBackground("empty")
                        setOnClickListener { onCellClicked(position) }
                    }
                    CellType.PEG -> {
                        background = createCellBackground("peg")
                        setOnClickListener { onCellClicked(position) }
                    }
                }
                contentDescription = buildCellContentDescription(row, col, cellType, false)
                isFocusable = cellType != CellType.INVALID
            }

            cellViews.add(cellView)
            gameGrid.addView(cellView)
        }
    }

    private fun buildCellContentDescription(
        row: Int,
        col: Int,
        cellType: CellType,
        selected: Boolean
    ): String? {
        val humanRow = row + 1
        val humanCol = col + 1
        return when (cellType) {
            CellType.INVALID -> null
            CellType.PEG -> if (selected)
                getString(R.string.cd_cell_peg_selected, humanRow, humanCol)
            else
                getString(R.string.cd_cell_peg, humanRow, humanCol)
            CellType.EMPTY -> getString(R.string.cd_cell_empty, humanRow, humanCol)
        }
    }

    private fun onCellClicked(position: Int) {
        if (!isGameStarted) startGameTimer()

        val result = gameEngine.handleCellClick(position)

        when (result.type) {
            ClickResult.Type.PEG_SELECTED -> {
                selectedPosition = position
                updateBoardVisuals()
                result.validMoves?.forEach { movePos ->
                    val view = cellViews[movePos]
                    view.background = createCellBackground("valid_move")
                    view.setOnClickListener { onCellClicked(movePos) }
                    val r = movePos / GameEngine.BOARD_SIZE
                    val c = movePos % GameEngine.BOARD_SIZE
                    view.contentDescription = getString(R.string.cd_cell_valid_move, r + 1, c + 1)
                }
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
            ClickResult.Type.MOVE_MADE -> {
                selectedPosition = null
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                animateMove(result) {
                    updateBoardVisuals()
                    updateUI()
                    checkGameEnd()
                }
            }
            ClickResult.Type.INVALID_MOVE -> {
                Toast.makeText(this, R.string.toast_invalid_move, Toast.LENGTH_SHORT).show()
                performHapticFeedback(HapticFeedbackConstants.REJECT)
                selectedPosition?.let { shakeView(cellViews[it]) }
            }
            ClickResult.Type.DESELECTED -> {
                selectedPosition = null
                updateBoardVisuals()
            }
        }
    }

    private fun animateMove(result: ClickResult, onEnd: () -> Unit) {
        val from = result.moveFrom
        val to = result.moveTo
        val captured = result.moveCaptured
        if (from == null || to == null || captured == null) {
            onEnd(); return
        }
        val pegView = cellViews[from]
        val targetView = cellViews[to]
        val capturedView = cellViews[captured]

        val dx = targetView.x - pegView.x
        val dy = targetView.y - pegView.y

        pegView.bringToFront()
        pegView.animate()
            .translationXBy(dx)
            .translationYBy(dy)
            .setDuration(200)
            .withStartAction {
                capturedView.animate()
                    .alpha(0f)
                    .scaleX(0.2f)
                    .scaleY(0.2f)
                    .setDuration(180)
                    .start()
            }
            .withEndAction {
                pegView.translationX = 0f
                pegView.translationY = 0f
                capturedView.alpha = 1f
                capturedView.scaleX = 1f
                capturedView.scaleY = 1f
                onEnd()
            }
            .start()
    }

    private fun shakeView(view: View) {
        view.animate()
            .translationXBy(dp(6).toFloat())
            .setDuration(50)
            .withEndAction {
                view.animate().translationXBy((-dp(12)).toFloat()).setDuration(50).withEndAction {
                    view.animate().translationXBy(dp(6).toFloat()).setDuration(50).start()
                }.start()
            }.start()
    }

    private fun updateBoardVisuals() {
        for (position in 0 until GameEngine.TOTAL_CELLS) {
            val row = position / GameEngine.BOARD_SIZE
            val col = position % GameEngine.BOARD_SIZE
            val cellType = gameEngine.getBoard()[row][col]
            val cellView = cellViews[position]

            when (cellType) {
                CellType.INVALID -> cellView.visibility = View.INVISIBLE
                CellType.EMPTY -> {
                    cellView.background = createCellBackground("empty")
                    cellView.setOnClickListener { onCellClicked(position) }
                }
                CellType.PEG -> {
                    cellView.background = if (position == selectedPosition)
                        createCellBackground("selected")
                    else
                        createCellBackground("peg")
                    cellView.setOnClickListener { onCellClicked(position) }
                }
            }
            cellView.contentDescription = buildCellContentDescription(
                row, col, cellType, position == selectedPosition
            )
        }
    }

    private fun updateUI() {
        tvMoveCount.text = getString(R.string.label_moves, gameEngine.getMoveCount())
        if (isGameStarted || currentGameTimeSeconds > 0) {
            updateTimeDisplay()
        } else {
            tvGameTime.text = getString(R.string.label_time_pending)
        }
    }

    private fun checkGameEnd() {
        val gameState = gameEngine.getGameState()
        val remainingPegs = gameEngine.getRemainingPegsCount()

        when (gameState) {
            GameState.PERFECT_WIN -> {
                stopGameTimer()
                Toast.makeText(this, R.string.toast_perfect_win, Toast.LENGTH_LONG).show()
                playScoreSound(200)
                saveGameRecord(remainingPegs)
                showScoreDialog(remainingPegs)
            }
            GameState.WIN -> {
                stopGameTimer()
                Toast.makeText(this, R.string.toast_win, Toast.LENGTH_LONG).show()
                saveGameRecord(remainingPegs)
                showScoreDialog(remainingPegs)
            }
            GameState.GAME_OVER -> {
                stopGameTimer()
                Toast.makeText(
                    this,
                    getString(R.string.toast_game_over, remainingPegs),
                    Toast.LENGTH_LONG
                ).show()
                val score = gameEngine.calculateScore(remainingPegs)
                if (score == 0) playScoreSound(0)
                saveGameRecord(remainingPegs)
                showScoreDialog(remainingPegs)
            }
            GameState.IN_PROGRESS -> Unit
        }
    }

    private fun playScoreSound(score: Int) {
        if (!soundEnabled) return
        try {
            val player = when (score) {
                200 -> perfectScorePlayer
                0 -> zeroScorePlayer
                else -> null
            } ?: return
            if (player.isPlaying) {
                player.stop(); player.prepare()
            }
            player.start()
        } catch (e: Exception) {
            Log.e(TAG, "Sound playback error", e)
        }
    }

    private fun toggleSound() {
        soundEnabled = !soundEnabled
        sharedPreferences.edit().putBoolean("sound_enabled", soundEnabled).apply()
        updateSoundButton()
        Toast.makeText(
            this,
            if (soundEnabled) R.string.toast_sound_on else R.string.toast_sound_off,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun updateSoundButton() {
        val button = soundButton ?: return
        button.setImageResource(
            if (soundEnabled) android.R.drawable.ic_lock_silent_mode_off
            else android.R.drawable.ic_lock_silent_mode
        )
        button.contentDescription = getString(
            if (soundEnabled) R.string.cd_sound_on else R.string.cd_sound_off
        )
    }

    private fun showScoreDialog(remainingPegs: Int) {
        val score = gameEngine.calculateScore(remainingPegs)
        val imageFileName = "score_${if (remainingPegs <= 8) remainingPegs else 9}"

        val builder = AlertDialog.Builder(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(8))
        }

        val imageView = ImageView(this).apply {
            val imageHeight = (resources.displayMetrics.heightPixels * 0.35).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                imageHeight
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            contentDescription = getString(R.string.cd_score_image, score, remainingPegs)
            try {
                val resourceId = resources.getIdentifier(imageFileName, "drawable", packageName)
                if (resourceId != 0) setImageResource(resourceId)
            } catch (_: Exception) {
            }
        }
        content.addView(imageView)

        val scoreText = TextView(this).apply {
            text = getString(R.string.dialog_score_title, score)
            textSize = 24f
            setTypeface(null, Typeface.BOLD)
            setTextColor(color(R.color.dialog_score_text))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(16), dp(12), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(color(R.color.dialog_score_bg))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(2), color(R.color.dialog_score_stroke))
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(12), 0, dp(4)) }
            layoutParams = lp
        }
        content.addView(scoreText)

        builder.setView(content)
        builder.setPositiveButton(R.string.btn_play_again) { d, _ ->
            d.dismiss(); restartGame()
        }
        builder.setNeutralButton(R.string.btn_share) { _, _ ->
            shareScore(score, remainingPegs)
        }
        builder.setNegativeButton(R.string.btn_close, null)
        val dialog = builder.create()
        dialog.show()
    }

    private fun shareScore(score: Int, remainingPegs: Int) {
        val message = getString(
            R.string.share_message,
            score,
            remainingPegs,
            formatTime(currentGameTimeSeconds)
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.btn_share)))
    }

    private fun confirmRestart() {
        if (gameEngine.getMoveCount() <= 3 || gameEngine.getGameState() != GameState.IN_PROGRESS) {
            restartGame()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_restart_title)
            .setMessage(R.string.dialog_restart_message)
            .setPositiveButton(R.string.btn_yes) { _, _ -> restartGame() }
            .setNegativeButton(R.string.btn_no, null)
            .show()
    }

    private fun restartGame() {
        selectedPosition = null
        stopGameTimer()
        hintRunnable?.let { hintHandler.removeCallbacks(it) }
        gameEngine.resetGame()
        createGameBoard()
        updateUI()
        isGameStarted = false
        currentGameTimeSeconds = 0
        tvGameTime.text = getString(R.string.label_time_pending)
    }

    private fun undoMove() {
        val gameState = gameEngine.getGameState()
        if (gameState == GameState.GAME_OVER || gameState == GameState.WIN || gameState == GameState.PERFECT_WIN) {
            Toast.makeText(this, R.string.toast_undo_blocked, Toast.LENGTH_SHORT).show()
            return
        }
        if (gameEngine.undoMove()) {
            selectedPosition = null
            updateBoardVisuals()
            updateUI()
            Toast.makeText(this, R.string.toast_undo_done, Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, R.string.toast_undo_empty, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showHint() {
        val gameState = gameEngine.getGameState()
        if (gameState == GameState.GAME_OVER || gameState == GameState.WIN || gameState == GameState.PERFECT_WIN) {
            Toast.makeText(this, R.string.toast_hint_blocked, Toast.LENGTH_SHORT).show()
            return
        }
        val hint = gameEngine.getHint()
        if (hint != null) {
            showHintVisual(hint.from, hint.to)
        } else {
            Toast.makeText(this, R.string.toast_hint_none, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showHintVisual(fromPosition: Int, toPosition: Int) {
        hintRunnable?.let { hintHandler.removeCallbacks(it) }

        val originalFromBackground = cellViews[fromPosition].background
        val originalToBackground = cellViews[toPosition].background

        cellViews[fromPosition].background = createCellBackground("hint_source")
        cellViews[toPosition].background = createCellBackground("hint_target")

        hintRunnable = Runnable {
            try {
                cellViews[fromPosition].background = originalFromBackground
                cellViews[toPosition].background = originalToBackground
                updateBoardVisuals()
            } catch (_: Exception) {
            }
        }
        hintHandler.postDelayed(hintRunnable!!, 2500)
    }

    private fun saveGameRecord(remainingPegs: Int) {
        val score = gameEngine.calculateScore(remainingPegs)
        val currentDate = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date())
        val existingHistory = getGameHistory().toMutableList()
        val newRecord = GameRecord(remainingPegs, score, gameEngine.getMoveCount(), currentDate)
        existingHistory.add(0, newRecord)
        if (existingHistory.size > 20) existingHistory.removeAt(existingHistory.size - 1)

        val editor = sharedPreferences.edit()
        existingHistory.forEachIndexed { index, record ->
            editor.putString(
                "game_$index",
                "${record.remainingPegs},${record.score},${record.moves},${record.date}"
            )
        }
        editor.putInt("history_count", existingHistory.size)
        editor.apply()

        val storedName = sharedPreferences.getString("player_name", null)
        if (!storedName.isNullOrBlank()) {
            saveLeaderRecord(remainingPegs, score, currentGameTimeSeconds, currentDate)
        }
    }

    private fun saveLeaderRecord(remainingPegs: Int, score: Int, gameTimeSeconds: Int, date: String) {
        val ref = leaderboardRef ?: return
        val uid = firebaseAuth?.currentUser?.uid ?: return

        // Sunucu tarafı rate-limit'i ek olarak client tarafında da uygula (10sn)
        val now = System.currentTimeMillis()
        if (now - lastLeaderboardWriteAt < 10_000L) return
        lastLeaderboardWriteAt = now

        // İstemci tarafı sanitizasyon — sunucu kuralları ayrıca reddedecek ama
        // gereksiz reddedilen istek olmaması için burada da filtre uygula
        val sanitizedName = playerName
            .replace(Regex("[<>\"'`\\\\]"), "")
            .trim()
            .take(20)
        if (sanitizedName.isEmpty()) return

        val dateOnly = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date())
        val newLeaderRecord = mapOf(
            "playerName" to sanitizedName,
            "remainingPegs" to remainingPegs,
            "score" to score,
            "moves" to gameEngine.getMoveCount(),
            "gameTimeSeconds" to gameTimeSeconds,
            "date" to date,
            "dateOnly" to dateOnly,
            "timestamp" to now,
            "uid" to uid
        )
        ref.push().setValue(newLeaderRecord)
            .addOnFailureListener {
                Log.e(TAG, "Leaderboard write rejected (likely by rules)", it)
                Toast.makeText(this, R.string.toast_leaderboard_save_failed, Toast.LENGTH_SHORT).show()
            }
    }

    private fun getGameHistory(): List<GameRecord> {
        val history = mutableListOf<GameRecord>()
        val count = sharedPreferences.getInt("history_count", 0)
        for (i in 0 until count) {
            val recordString = sharedPreferences.getString("game_$i", "") ?: ""
            if (recordString.isNotEmpty()) {
                val parts = recordString.split(",")
                if (parts.size == 4) {
                    history.add(
                        GameRecord(
                            remainingPegs = parts[0].toInt(),
                            score = parts[1].toInt(),
                            moves = parts[2].toInt(),
                            date = parts[3]
                        )
                    )
                }
            }
        }
        return history
    }

    private fun showHistoryDialog() {
        val history = getGameHistory()
        if (history.isEmpty()) {
            Toast.makeText(this, R.string.toast_history_empty, Toast.LENGTH_SHORT).show()
            return
        }

        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        history.forEachIndexed { index, record ->
            val row = TextView(this).apply {
                text = getString(
                    R.string.history_row,
                    index + 1, record.date, record.remainingPegs, record.score, record.moves
                )
                textSize = 14f
                setTextColor(color(R.color.text_secondary))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(if (index % 2 == 0) color(R.color.row_alt_bg) else color(R.color.row_bg))
                    cornerRadius = dp(8).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(2), 0, dp(2)) }
            }
            list.addView(row)
        }
        scroll.addView(list)

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.dialog_history_title, history.size))
            .setView(scroll)
            .setNegativeButton(R.string.btn_close, null)
            .setNeutralButton(R.string.btn_clear) { _, _ -> confirmClearHistory() }
            .show()
    }

    private fun confirmClearHistory() {
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_clear_title)
            .setMessage(R.string.dialog_clear_message)
            .setPositiveButton(R.string.btn_yes) { _, _ ->
                val name = sharedPreferences.getString("player_name", null)
                val soundPref = sharedPreferences.getBoolean("sound_enabled", true)
                val tutorialShown = sharedPreferences.getBoolean("tutorial_shown", false)
                sharedPreferences.edit().clear()
                    .putString("player_name", name)
                    .putBoolean("sound_enabled", soundPref)
                    .putBoolean("tutorial_shown", tutorialShown)
                    .apply()
                Toast.makeText(this, R.string.toast_history_cleared, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.btn_no, null)
            .show()
    }

    private fun showLeaderboard() {
        val ref = leaderboardRef
        if (ref == null) {
            Toast.makeText(this, R.string.toast_leaderboard_error, Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, R.string.toast_leaderboard_loading, Toast.LENGTH_SHORT).show()
        val query: Query = ref.orderByChild("timestamp").limitToLast(LEADERBOARD_FETCH_LIMIT)
        query.get().addOnSuccessListener { snapshot ->
            if (snapshot.childrenCount == 0L) {
                Toast.makeText(this, R.string.toast_leaderboard_empty, Toast.LENGTH_SHORT).show()
            } else {
                showDualLeaderDialog(snapshot)
            }
        }.addOnFailureListener {
            Toast.makeText(this, R.string.toast_leaderboard_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showDualLeaderDialog(snapshot: DataSnapshot) {
        val allLeaders = mutableListOf<LeaderRecord>()
        val today = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date())

        for (child in snapshot.children) {
            val name = child.child("playerName").getValue(String::class.java) ?: "?"
            val pegs = child.child("remainingPegs").getValue(Int::class.java) ?: 9
            val score = child.child("score").getValue(Int::class.java) ?: 0
            val time = child.child("gameTimeSeconds").getValue(Int::class.java) ?: 0
            val moves = child.child("moves").getValue(Int::class.java) ?: 0
            val date = child.child("date").getValue(String::class.java) ?: ""
            allLeaders.add(LeaderRecord(name, pegs, score, moves, time, date))
        }

        val uniqueLeaders = allLeaders
            .groupBy { it.playerName }
            .map { (_, records) ->
                records.minWithOrNull(
                    compareBy<LeaderRecord> { it.remainingPegs }.thenBy { it.gameTimeSeconds }
                ) ?: records.first()
            }
            .sortedWith(compareBy<LeaderRecord> { it.remainingPegs }.thenBy { it.gameTimeSeconds })

        val todayLeaders = allLeaders.filter {
            val recordDate = try {
                val parts = it.date.split(" ")[0]
                val year = Calendar.getInstance().get(Calendar.YEAR)
                "$parts.$year"
            } catch (_: Exception) {
                ""
            }
            recordDate == today
        }.sortedWith(compareBy<LeaderRecord> { it.remainingPegs }.thenBy { it.gameTimeSeconds })
            .take(5)

        val scroll = ScrollView(this)
        val contentLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }

        contentLayout.addView(sectionHeader(
            getString(R.string.dialog_all_time_title),
            R.color.all_time_header_bg,
            R.color.all_time_header_text
        ))

        uniqueLeaders.take(10).forEachIndexed { index, record ->
            contentLayout.addView(buildLeaderRow(record, index, isTodayTable = false))
        }

        contentLayout.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(12)
            )
        })

        contentLayout.addView(sectionHeader(
            getString(R.string.dialog_today_title),
            R.color.today_header_bg,
            R.color.today_header_text
        ))

        if (todayLeaders.isEmpty()) {
            val emptyView = TextView(this).apply {
                text = getString(R.string.dialog_today_empty)
                textSize = 14f
                setTextColor(color(R.color.text_hint))
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(16), dp(20), dp(16))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(color(R.color.empty_state_bg))
                    cornerRadius = dp(8).toFloat()
                }
            }
            contentLayout.addView(emptyView)
        } else {
            todayLeaders.forEachIndexed { index, record ->
                contentLayout.addView(buildLeaderRow(record, index, isTodayTable = true))
            }
        }

        scroll.addView(contentLayout)

        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_leaderboard_title)
            .setView(scroll)
            .setNegativeButton(R.string.btn_close, null)
            .show()
    }

    private fun sectionHeader(text: String, bgRes: Int, textRes: Int): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(color(textRes))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(color(bgRes))
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(8)) }
        }
    }

    private fun buildLeaderRow(record: LeaderRecord, index: Int, isTodayTable: Boolean): TextView {
        val timeText = formatTime(record.gameTimeSeconds)
        val medal = if (isTodayTable) {
            when (index) { 0 -> "🔥"; 1 -> "⚡"; 2 -> "💫"; else -> "${index + 1}." }
        } else {
            when (index) { 0 -> "🥇"; 1 -> "🥈"; 2 -> "🥉"; else -> "${index + 1}." }
        }
        return TextView(this).apply {
            text = getString(
                R.string.leaderboard_row,
                medal, record.playerName,
                record.remainingPegs, record.score, timeText, record.moves
            )
            textSize = 13f
            setTextColor(color(R.color.text_secondary))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                val bgColor = if (isTodayTable) {
                    when (index) {
                        0 -> color(R.color.today_rank1_bg)
                        1 -> color(R.color.today_rank2_bg)
                        2 -> color(R.color.today_rank3_bg)
                        else -> color(R.color.today_default_bg)
                    }
                } else {
                    when (index) {
                        0 -> color(R.color.medal_gold_bg)
                        1 -> color(R.color.medal_silver_bg)
                        2 -> color(R.color.medal_bronze_bg)
                        else -> if (index % 2 == 0) color(R.color.row_alt_bg) else color(R.color.row_bg)
                    }
                }
                setColor(bgColor)
                cornerRadius = dp(8).toFloat()
                if (!isTodayTable && index < 3) {
                    val stroke = when (index) {
                        0 -> color(R.color.medal_gold_stroke)
                        1 -> color(R.color.medal_silver_stroke)
                        else -> color(R.color.medal_bronze_stroke)
                    }
                    setStroke(dp(2), stroke)
                }
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(3), 0, dp(3)) }
        }
    }

    private fun showChangeNameDialog(firstLaunch: Boolean) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }

        if (firstLaunch) {
            val subtitle = TextView(this).apply {
                text = getString(R.string.dialog_name_first_message)
                textSize = 14f
                setTextColor(color(R.color.text_hint))
                setPadding(0, 0, 0, dp(12))
            }
            container.addView(subtitle)
        } else {
            val currentView = TextView(this).apply {
                text = getString(R.string.dialog_name_current, playerName)
                textSize = 14f
                setTextColor(color(R.color.text_hint))
                setPadding(0, 0, 0, dp(8))
            }
            container.addView(currentView)
        }

        val editText = EditText(this).apply {
            hint = getString(R.string.dialog_name_hint)
            textSize = 16f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            filters = arrayOf(InputFilter.LengthFilter(20))
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            if (!firstLaunch) setText(playerName)
        }
        container.addView(editText)

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (firstLaunch) R.string.dialog_name_first_title else R.string.dialog_name_title)
            .setView(container)
            .setPositiveButton(R.string.btn_save, null)
            .setNegativeButton(R.string.btn_cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newName = editText.text.toString().trim()
                if (newName.isNotEmpty() && newName.length <= 20) {
                    playerName = newName
                    sharedPreferences.edit().putString("player_name", playerName).apply()
                    Toast.makeText(
                        this,
                        getString(R.string.toast_name_saved, playerName),
                        Toast.LENGTH_SHORT
                    ).show()
                    dialog.dismiss()
                } else {
                    Toast.makeText(this, R.string.toast_name_invalid, Toast.LENGTH_SHORT).show()
                }
            }
        }
        dialog.show()
    }

    private fun showTutorialDialog(firstLaunch: Boolean) {
        AlertDialog.Builder(this)
            .setTitle(R.string.tutorial_title)
            .setMessage(R.string.tutorial_body)
            .setPositiveButton(R.string.tutorial_dismiss) { d, _ ->
                d.dismiss()
                sharedPreferences.edit().putBoolean("tutorial_shown", true).apply()
                if (firstLaunch && sharedPreferences.getString("player_name", null).isNullOrBlank()) {
                    showChangeNameDialog(firstLaunch = true)
                }
            }
            .setCancelable(false)
            .show()
    }

    private fun performHapticFeedback(type: Int) {
        try {
            window.decorView.performHapticFeedback(type)
        } catch (_: Exception) {
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun color(res: Int): Int = ContextCompat.getColor(this, res)

    companion object {
        private const val TAG = "SoloTest"
        private const val LEADERBOARD_FETCH_LIMIT = 200
    }
}
