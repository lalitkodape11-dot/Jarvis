package com.example.phonehandler

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var audio: AudioManager
    private lateinit var status: TextView
    private lateinit var input: EditText

    private var pendingAfterPermission: (() -> Unit)? = null

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result.values.all { it }) {
                pendingAfterPermission?.invoke()
            } else {
                say("Permission allow karo, bina permission ke ye kaam nahi karega")
            }
            pendingAfterPermission = null
        }

    private val speechLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val text = r.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!text.isNullOrBlank()) {
                input.setText(text)
                runCommand(text)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        status = findViewById(R.id.statusText)
        input = findViewById(R.id.commandInput)

        setupCommands()
        setupBrightness()
        setupVolume()
        setupSoundMode()
        setupTorch()
        setupShortcuts()
    }

    // ---------- Commands: open app / call (type or speak) ----------
    private fun setupCommands() {
        findViewById<Button>(R.id.btnGo).setOnClickListener { runCommand(input.text.toString()) }

        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                runCommand(input.text.toString())
                true
            } else false
        }

        findViewById<Button>(R.id.btnMic).setOnClickListener {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Bolo: 'WhatsApp kholo' ya 'Mummy ko call karo'")
            }
            try {
                speechLauncher.launch(intent)
            } catch (e: Exception) {
                say("Voice input is phone par available nahi hai")
            }
        }
    }

    private val callWords = setOf("call", "dial", "phone", "laga", "lagao", "lagana")
    private val openWords = setOf("open", "kholo", "khol", "start", "chalu", "chalao")
    private val fillers = setOf(
        "jarvis", "please", "plz", "ko", "karo", "kar", "do", "de", "the", "a", "app"
    )

    private fun runCommand(raw: String) {
        val words = raw.trim().lowercase(Locale.getDefault()).split(" ").filter { it.isNotBlank() }
        if (words.isEmpty()) {
            say("Kuch likho ya bolo, jaise: open whatsapp / call 9876543210")
            return
        }
        val target = words
            .filter { it !in callWords && it !in openWords && it !in fillers }
            .joinToString(" ")

        when {
            words.any { it in callWords } -> {
                if (target.isEmpty()) say("Kisko call karna hai? Naam ya number batao")
                else callTarget(target)
            }
            words.any { it in openWords } -> {
                if (target.isEmpty()) say("Kaunsa app kholna hai?")
                else openApp(target)
            }
            else -> say("Samajh nahi aaya. Try: 'open youtube' ya 'call mummy'")
        }
    }

    // ---------- Open any installed app ----------
    private fun openApp(name: String) {
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)

        val match = apps.firstOrNull { it.loadLabel(pm).toString().equals(name, ignoreCase = true) }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(name) }

        if (match == null) {
            say("'$name' naam ka app nahi mila")
            return
        }
        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
        if (launch == null) {
            say("Ye app open nahi ho sakta")
        } else {
            say("Opening ${match.loadLabel(pm)}...")
            startActivity(launch)
        }
    }

    // ---------- Call a number or a contact name ----------
    private fun callTarget(target: String) {
        val compact = target.replace(" ", "")
        if (compact.matches(Regex("\\+?[0-9]{3,15}"))) {
            withPermissions(arrayOf(Manifest.permission.CALL_PHONE)) { dial(compact) }
        } else {
            withPermissions(
                arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS)
            ) {
                val number = findContactNumber(target)
                if (number == null) say("Contact '$target' nahi mila") else dial(number)
            }
        }
    }

    private fun dial(number: String) {
        say("Calling $number...")
        startActivity(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number))))
    }

    private fun findContactNumber(name: String): String? {
        val phone = ContactsContract.CommonDataKinds.Phone
        contentResolver.query(
            phone.CONTENT_URI,
            arrayOf(phone.NUMBER),
            "${phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$name%"),
            null
        )?.use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return null
    }

    private fun withPermissions(perms: Array<String>, action: () -> Unit) {
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            action()
        } else {
            pendingAfterPermission = action
            permLauncher.launch(missing.toTypedArray())
        }
    }

    // ---------- Brightness ----------
    private fun setupBrightness() {
        val seek = findViewById<SeekBar>(R.id.brightnessSeek)
        try {
            seek.progress = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        } catch (e: Exception) {
            seek.progress = 128
        }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, value: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (!Settings.System.canWrite(this@MainActivity)) {
                    say("Allow 'Modify system settings' for this app, then try again")
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                            .setData(Uri.parse("package:$packageName"))
                    )
                    return
                }
                Settings.System.putInt(
                    contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, value.coerceIn(1, 255))
            }

            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
    }

    // ---------- Volume ----------
    private fun setupVolume() {
        val seek = findViewById<SeekBar>(R.id.volumeSeek)
        seek.max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        seek.progress = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
            }

            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
    }

    // ---------- Sound mode ----------
    private fun setupSoundMode() {
        findViewById<Button>(R.id.btnNormal).setOnClickListener {
            audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
            say("Sound: Normal")
        }
        findViewById<Button>(R.id.btnVibrate).setOnClickListener {
            audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
            say("Sound: Vibrate")
        }
        findViewById<Button>(R.id.btnSilent).setOnClickListener {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (!nm.isNotificationPolicyAccessGranted) {
                say("Allow 'Do Not Disturb access' for this app, then try again")
                startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            } else {
                audio.ringerMode = AudioManager.RINGER_MODE_SILENT
                say("Sound: Silent")
            }
        }
    }

    // ---------- Flashlight ----------
    private fun setupTorch() {
        val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val sw = findViewById<Switch>(R.id.torchSwitch)
        sw.setOnCheckedChangeListener { _, on ->
            try {
                cm.setTorchMode(cm.cameraIdList[0], on)
                say(if (on) "Flashlight ON" else "Flashlight OFF")
            } catch (e: Exception) {
                say("Flashlight not available on this phone")
                sw.isChecked = false
            }
        }
    }

    // ---------- Quick shortcuts ----------
    private fun setupShortcuts() {
        findViewById<Button>(R.id.btnWifi).setOnClickListener {
            val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS
            open(Intent(action))
        }
        findViewById<Button>(R.id.btnBluetooth).setOnClickListener {
            open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
        findViewById<Button>(R.id.btnBattery).setOnClickListener {
            open(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
        }
        findViewById<Button>(R.id.btnStorage).setOnClickListener {
            open(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
        }
        findViewById<Button>(R.id.btnCamera).setOnClickListener {
            open(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        }
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            say("This screen is not available on your phone")
        }
    }

    private fun say(msg: String) {
        status.text = msg
    }
}
