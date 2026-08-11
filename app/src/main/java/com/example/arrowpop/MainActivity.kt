package com.example.arrowpop

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.media.AudioManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.media.ToneGenerator
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : AppCompatActivity(), ArrowGameView.Listener, LobbyView.Listener,
    LevelSelectView.Listener, ShopView.Listener {
    private lateinit var gameView: ArrowGameView
    private lateinit var lobbyView: LobbyView
    private lateinit var levelSelectView: LevelSelectView
    private lateinit var shopView: ShopView
    private lateinit var progress: GameProgress
    private var currentScreen = Screen.LOBBY
    private var toneGenerator: ToneGenerator? = null
    private var backgroundMusic: MediaPlayer? = null
    private var soundPool: SoundPool? = null
    private var successSoundId = 0
    private var failureSoundId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        progress = GameProgress(this)
        prepareAudio()
        showLobby()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    currentScreen == Screen.LOBBY -> finish()
                    currentScreen == Screen.LEVELS || currentScreen == Screen.SHOP -> showLobby()
                    gameView.isPaused() -> showLobby()
                    else -> gameView.showPause()
                }
            }
        })
    }

    override fun onStop() {
        if (!isChangingConfigurations && currentScreen == Screen.GAME && ::gameView.isInitialized) {
            gameView.showPause()
        }
        pauseBackgroundMusic()
        super.onStop()
    }

    override fun onStart() {
        super.onStart()
        startBackgroundMusic()
    }

    override fun onDestroy() {
        toneGenerator?.release()
        toneGenerator = null
        backgroundMusic?.release()
        backgroundMusic = null
        soundPool?.release()
        soundPool = null
        super.onDestroy()
    }

    override fun onSettingsRequested() {
        val choices = arrayOf("背景音乐", "游戏音效", "触感反馈")
        val checked = booleanArrayOf(progress.musicEnabled, progress.soundEnabled, progress.hapticsEnabled)
        val builder = AlertDialog.Builder(this)
            .setTitle("游戏设置")
            .setMultiChoiceItems(choices, checked) { _, which, enabled ->
                checked[which] = enabled
            }
            .setMessage(
                "每关限时 5 分 30 秒。点击被挡住的箭头会失去一颗生命。\n\n" +
                    "音乐：Fluffing a Duck — Kevin MacLeod（CC BY 3.0）\n" +
                    "音效：Kenney Interface Sounds（CC0）",
            )
            .setPositiveButton("保存") { _, _ ->
                progress.musicEnabled = checked[0]
                progress.soundEnabled = checked[1]
                progress.hapticsEnabled = checked[2]
                if (progress.musicEnabled) startBackgroundMusic() else pauseBackgroundMusic()
                Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("关闭", null)
        if (currentScreen == Screen.GAME && ::gameView.isInitialized) {
            builder.setNeutralButton("重开本关") { _, _ -> gameView.restartLevel() }
        }
        builder.show()
    }

    override fun onFeedbackRequested() {
        AlertDialog.Builder(this)
            .setTitle("反馈与玩法")
            .setMessage(
                "点击箭头，让整条箭头沿箭头方向飞出棋盘。移动路线上的其他箭头或自身身体都会造成阻挡。\n\n" +
                    "每关有 3 颗生命和 5 分 30 秒时间；提示会高亮一个安全箭头，提示与自动共用辅助次数。通关金币由用时、剩余生命和是否使用提示共同决定。\n\n" +
                    "剩余时间超过 2 分钟、无提示且无失误可得三星；最后 1 分钟内通关为一星，其余为二星。游戏进度会自动保存。",
            )
            .setPositiveButton("发送反馈") { _, _ -> sendFeedbackEmail() }
            .setNegativeButton("知道了", null)
            .show()
    }

    override fun onThemeRequested() {
        val names = arrayOf("薰衣草", "薄荷绿", "蜜桃橙", "静谧蓝")
        var selected = progress.colorTheme
        AlertDialog.Builder(this)
            .setTitle("选择主题")
            .setSingleChoiceItems(names, selected) { _, which -> selected = which }
            .setPositiveButton("应用") { _, _ ->
                progress.colorTheme = selected
                when (currentScreen) {
                    Screen.LOBBY -> lobbyView.setPalette(selected)
                    Screen.LEVELS -> levelSelectView.setPalette(selected)
                    Screen.SHOP -> shopView.setPalette(selected)
                    Screen.GAME -> gameView.setPalette(selected)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    override fun onLevelPickerRequested() {
        showLevelSelect()
    }

    override fun onHomeRequested() {
        showLobby()
    }

    override fun onStartGame() {
        startGame(progress.selectedLevel)
    }

    override fun onSelectLevel() {
        showLevelSelect()
    }

    override fun onShop() {
        showShopScreen()
    }

    override fun onLobbySettings() {
        onSettingsRequested()
    }

    override fun onBackFromLevels() {
        showLobby()
    }

    override fun onLevelSelected(level: Int) {
        progress.selectedLevel = level
        startGame(level)
    }

    override fun onBackFromShop() {
        showLobby()
    }

    override fun onBuySmartPotion() {
        if (progress.purchaseAssists(1, ShopView.POTION_PRICE)) {
            Toast.makeText(this, "聪明药水 +1", Toast.LENGTH_SHORT).show()
            refreshShop()
        } else {
            Toast.makeText(this, "金币不足", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onRunChanged(
        level: Int,
        removedIds: Set<Int>,
        hearts: Int,
        elapsedMs: Long,
        usedHint: Boolean,
    ) {
        progress.selectedLevel = level
        progress.saveRun(level, removedIds, hearts, elapsedMs, usedHint)
    }

    override fun onLevelCompleted(level: Int, coinsEarned: Int, starsEarned: Int) {
        progress.completeLevel(level, coinsEarned, starsEarned)
        progress.selectedLevel = maxOf(progress.selectedLevel, level + 1)
        gameView.setResourceCounts(progress.assistCredits, progress.coinBalance)
    }

    override fun onConsumeHint(): Boolean {
        if (progress.assistCredits <= 0) {
            Toast.makeText(this, "辅助次数不足，可在大厅商店购买", Toast.LENGTH_SHORT).show()
            return false
        }
        progress.assistCredits--
        return true
    }

    override fun onConsumeBooster(): Boolean {
        if (progress.assistCredits <= 0) {
            Toast.makeText(this, "辅助次数不足，可在大厅商店购买", Toast.LENGTH_SHORT).show()
            return false
        }
        progress.assistCredits--
        return true
    }

    override fun onEffect(effect: ArrowGameView.Effect) {
        if (progress.hapticsEnabled) {
            val feedback = when (effect) {
                ArrowGameView.Effect.BLOCKED -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    HapticFeedbackConstants.REJECT
                } else {
                    HapticFeedbackConstants.LONG_PRESS
                }
                ArrowGameView.Effect.COMPLETE,
                ArrowGameView.Effect.STAR_THREE,
                -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    HapticFeedbackConstants.CONFIRM
                } else {
                    HapticFeedbackConstants.KEYBOARD_TAP
                }
                ArrowGameView.Effect.FLY,
                ArrowGameView.Effect.STAR_ONE,
                ArrowGameView.Effect.STAR_TWO,
                -> HapticFeedbackConstants.KEYBOARD_TAP
                else -> HapticFeedbackConstants.CLOCK_TICK
            }
            gameView.performHapticFeedback(feedback)
        }
        if (!progress.soundEnabled) return
        if (effect == ArrowGameView.Effect.COMPLETE) {
            soundPool?.play(successSoundId, 0.56f, 0.56f, 1, 0, 0.90f)
            return
        }
        val starRate = when (effect) {
            ArrowGameView.Effect.STAR_ONE -> 1.00f
            ArrowGameView.Effect.STAR_TWO -> 1.16f
            ArrowGameView.Effect.STAR_THREE -> 1.34f
            else -> null
        }
        if (starRate != null) {
            val volume = if (effect == ArrowGameView.Effect.STAR_THREE) 0.88f else 0.72f
            soundPool?.play(successSoundId, volume, volume, 2, 0, starRate)
            return
        }
        if (effect == ArrowGameView.Effect.BLOCKED) {
            soundPool?.play(failureSoundId, 0.72f, 0.72f, 1, 0, 1f)
            return
        }
        val tone = when (effect) {
            ArrowGameView.Effect.FLY -> ToneGenerator.TONE_PROP_ACK
            ArrowGameView.Effect.BUTTON -> ToneGenerator.TONE_PROP_BEEP
            ArrowGameView.Effect.TAP -> return
            ArrowGameView.Effect.BLOCKED,
            ArrowGameView.Effect.COMPLETE,
            ArrowGameView.Effect.STAR_ONE,
            ArrowGameView.Effect.STAR_TWO,
            ArrowGameView.Effect.STAR_THREE,
            -> return
        }
        if (toneGenerator == null) toneGenerator = ToneGenerator(AudioManager.STREAM_MUSIC, 32)
        toneGenerator?.startTone(tone, 75)
    }

    private fun showLobby() {
        if (::gameView.isInitialized && currentScreen == Screen.GAME) gameView.showPause()
        currentScreen = Screen.LOBBY
        lobbyView = LobbyView(this).also {
            it.listener = this
            it.setPalette(progress.colorTheme)
        }
        refreshLobby()
        setContentView(lobbyView)
    }

    private fun refreshLobby() {
        if (!::lobbyView.isInitialized) return
        val level = progress.selectedLevel.coerceAtMost(progress.maxUnlockedLevel)
        if (level != progress.selectedLevel) progress.selectedLevel = level
        lobbyView.setState(
            selectedLevel = level,
            selectedStars = progress.bestStars(level),
            maxUnlockedLevel = progress.maxUnlockedLevel,
            coins = progress.coinBalance,
            assists = progress.assistCredits,
            totalStars = progress.totalStars(),
        )
    }

    private fun startGame(level: Int) {
        val safeLevel = level.coerceIn(1, progress.maxUnlockedLevel)
        if (::gameView.isInitialized && currentScreen == Screen.GAME) gameView.showPause()
        progress.selectedLevel = safeLevel
        currentScreen = Screen.GAME
        gameView = ArrowGameView(this).also {
            it.listener = this
            it.setPalette(progress.colorTheme)
            it.setResourceCounts(progress.assistCredits, progress.coinBalance)
        }
        setContentView(gameView)
        gameView.loadLevel(safeLevel, progress.savedRun(safeLevel))
    }

    private fun showLevelSelect() {
        if (::gameView.isInitialized && currentScreen == Screen.GAME) gameView.showPause()
        currentScreen = Screen.LEVELS
        val starArraySize = maxOf(51, progress.maxUnlockedLevel + 11)
        val stars = IntArray(starArraySize) { level ->
            if (level == 0) 0 else progress.bestStars(level)
        }
        levelSelectView = LevelSelectView(this).also {
            it.listener = this
            it.setPalette(progress.colorTheme)
            it.setState(progress.maxUnlockedLevel, progress.selectedLevel, stars)
        }
        setContentView(levelSelectView)
    }

    private fun showShopScreen() {
        if (::gameView.isInitialized && currentScreen == Screen.GAME) gameView.showPause()
        currentScreen = Screen.SHOP
        shopView = ShopView(this).also {
            it.listener = this
            it.setPalette(progress.colorTheme)
        }
        refreshShop()
        setContentView(shopView)
    }

    private fun refreshShop() {
        if (!::shopView.isInitialized) return
        shopView.setState(
            coins = progress.coinBalance,
            assists = progress.assistCredits,
            stars = progress.totalStars(),
        )
    }

    private fun prepareAudio() {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        soundPool = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(attributes)
            .build()
            .also {
                successSoundId = it.load(this, R.raw.sfx_success, 1)
                failureSoundId = it.load(this, R.raw.sfx_failure, 1)
            }
        backgroundMusic = MediaPlayer.create(this, R.raw.bgm_fluffing_a_duck)?.apply {
            isLooping = true
            setVolume(0.24f, 0.24f)
        }
    }

    private fun startBackgroundMusic() {
        if (!::progress.isInitialized || !progress.musicEnabled) return
        backgroundMusic?.let { player ->
            if (!player.isPlaying) player.start()
        }
    }

    private fun pauseBackgroundMusic() {
        backgroundMusic?.let { player ->
            if (player.isPlaying) player.pause()
        }
    }

    private fun sendFeedbackEmail() {
        val currentLevel = if (::gameView.isInitialized && currentScreen == Screen.GAME) {
            gameView.currentLevel()
        } else {
            progress.selectedLevel
        }
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:arrowpop.feedback@example.com")
            putExtra(Intent.EXTRA_SUBJECT, "箭头突围 · 游戏反馈")
            putExtra(Intent.EXTRA_TEXT, "关卡：$currentLevel\n\n反馈内容：\n")
        }
        try {
            startActivity(Intent.createChooser(intent, "选择邮件应用"))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "未找到邮件应用", Toast.LENGTH_SHORT).show()
        }
    }

    private enum class Screen { LOBBY, LEVELS, SHOP, GAME }
}
