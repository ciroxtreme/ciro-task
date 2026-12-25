package com.ciro.alarm.sync

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Backup otomatis ke Telegram, pola sama seperti AutoBackupManager
 * CiroDisiplin: JSON di-POST (application/octet-stream) ke Cloudflare
 * Worker yang sama dengan header X-Vault-Key / X-Note-Title / X-Action,
 * bedanya X-App-Source = "CiroTask" (tujuan Telegram saja, tanpa Drive).
 *
 * Dipicu dari TaskRepository tiap task disimpan / diedit / dihapus.
 * Mutasi beruntun (mis. centang selesai + bersihkan snooze) digabung
 * debounce 2,5 detik supaya cuma satu upload dengan data paling akhir.
 * Status terakhir + log 5 entri disimpan di prefs ciro_task_settings
 * (backup_last / backup_log) buat ditampilkan di Profil > Backup.
 */
object BackupManager {
    private const val ENDPOINT_URL = "https://cirovault-backup.ciroxtreme.workers.dev/upload"
    private const val VAULT_SECRET_KEY = "cirovault_secret_2026_ciro"

    const val PREF_AUTO = "backup_auto"
    const val PREF_MODE = "backup_mode"
    const val MODE_TELEGRAM = "telegram"
    const val MODE_INTERNAL = "internal"
    const val PREF_LAST = "backup_last"
    const val PREF_LOG = "backup_log"
    const val PREF_RESTORE_LAST = "restore_last"

    private const val DEBOUNCE_MS = 2_500L
    private const val MAX_LOG = 5

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    private var pendingJson: String? = null
    private var pendingTitle: String = "Data Task"
    private var pendingAction: String = "save"

    private fun prefs(context: Context) =
        context.getSharedPreferences("ciro_task_settings", Context.MODE_PRIVATE)

    fun isAutoEnabled(context: Context): Boolean =
        prefs(context).getBoolean(PREF_AUTO, true)

    fun setAutoEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(PREF_AUTO, enabled).apply()
        if (!enabled) cancelPending()
    }

    fun mode(context: Context): String =
        prefs(context).getString(PREF_MODE, MODE_TELEGRAM) ?: MODE_TELEGRAM

    fun setMode(context: Context, mode: String) {
        prefs(context).edit().putString(PREF_MODE, mode).apply()
    }

    /**
     * Backup otomatis setelah mutasi task. [action] "save" (task baru),
     * "edit", atau "delete". Diam saja kalau toggle Auto Backup OFF.
     */
    @Synchronized
    fun triggerAutoBackup(context: Context, jsonBackup: String, itemTitle: String, action: String) {
        if (!isAutoEnabled(context)) return
        val appContext = context.applicationContext
        pendingJson = jsonBackup
        pendingTitle = itemTitle
        pendingAction = action
        pending?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            val json: String?
            val title: String
            val act: String
            synchronized(this) {
                json = pendingJson; title = pendingTitle; act = pendingAction
                pending = null; pendingJson = null
            }
            if (json != null) send(appContext, json, title, act, isManual = false)
        }
        pending = runnable
        mainHandler.postDelayed(runnable, DEBOUNCE_MS)
    }

    /** Tombol "$ backup sekarang" di Profil: langsung kirim, abaikan toggle. */
    @Synchronized
    fun backupNow(context: Context, jsonBackup: String) {
        cancelPending()
        val appContext = context.applicationContext
        toast(appContext, if (mode(appContext) == MODE_INTERNAL) "💾 Menyimpan cadangan ke penyimpanan internal..." else "☁️ Mengunggah cadangan ke Telegram...")
        send(appContext, jsonBackup, "Data Task", "manual", isManual = true)
    }


    /**
     * Batalkan upload auto-backup yang masih menunggu debounce.
     * Dipakai sebelum restore supaya data lama tidak terkirim sesudahnya.
     */
    @Synchronized
    fun cancelPendingBackup() = cancelPending()

    /** Catat restore dari file ke log Profil > Backup sebagai [RESTORE]. */
    fun recordRestore(context: Context, fileName: String, total: Int, done: Int) {
        val now = System.currentTimeMillis()
        val jam = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
        val tanggal = SimpleDateFormat("d MMM yyyy HH:mm", Locale("id", "ID")).format(Date(now))
        val entry = "$jam [RESTORE] $fileName · $total task ($done selesai) · FILE \u2713"
        val prefs = prefs(context)
        val oldLog = prefs.getString(PREF_LOG, "") ?: ""
        val log = (listOf(entry) + oldLog.lines().filter { it.isNotBlank() })
            .take(MAX_LOG).joinToString("\n")
        prefs.edit()
            .putString(PREF_RESTORE_LAST, "$tanggal · $total task dari $fileName")
            .putString(PREF_LOG, log)
            .apply()
    }

    @Synchronized
    private fun cancelPending() {
        pending?.let { mainHandler.removeCallbacks(it) }
        pending = null
        pendingJson = null
    }

    private fun send(
        context: Context, jsonBackup: String, itemTitle: String,
        action: String, isManual: Boolean
    ) {
        if (mode(context) == MODE_INTERNAL) saveInternal(context, jsonBackup, itemTitle, action, isManual)
        else upload(context, jsonBackup, itemTitle, action, isManual)
    }

    private fun saveInternal(
        context: Context, jsonBackup: String, itemTitle: String,
        action: String, isManual: Boolean
    ) {
        Thread {
            var ok = false
            var detail = ""
            try {
                val dir = File(context.getExternalFilesDir(null), "backup")
                dir.mkdirs()
                File(dir, "cirotask-backup.cirotask").writeText(jsonBackup, Charsets.UTF_8)
                ok = true
            } catch (e: Exception) {
                detail = e.message ?: "gagal menulis file"
            }
            recordResult(context, action, itemTitle, ok, detail, internal = true)
            if (isManual) {
                toast(context, if (ok) "✅ Cadangan tersimpan di penyimpanan internal!" else "❌ Gagal simpan cadangan ($detail)")
            }
        }.start()
    }

    private fun upload(
        context: Context, jsonBackup: String, itemTitle: String,
        action: String, isManual: Boolean
    ) {
        Thread {
            var ok = false
            var detail = ""
            try {
                val bytes = jsonBackup.toByteArray(Charsets.UTF_8)
                if (bytes.isEmpty()) {
                    detail = "data kosong"
                } else {
                    val conn = (URL(ENDPOINT_URL).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 15_000
                        readTimeout = 15_000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/octet-stream")
                        setRequestProperty("X-Vault-Key", VAULT_SECRET_KEY)
                        setRequestProperty("X-Note-Title", headerSafe(itemTitle))
                        setRequestProperty("X-Action", action)
                        setRequestProperty("X-App-Source", "CiroTask")
                    }
                    conn.outputStream.use { out ->
                        out.write(bytes)
                        out.flush()
                    }
                    val code = conn.responseCode
                    ok = code in 200..299
                    detail = "HTTP $code"
                    conn.disconnect()
                }
            } catch (e: Exception) {
                detail = e.message ?: "cek koneksi internet"
            }
            recordResult(context, action, itemTitle, ok, detail, internal = false)
            if (isManual) {
                toast(
                    context,
                    if (ok) "✅ Cadangan terkirim ke Telegram!"
                    else "❌ Gagal kirim cadangan ($detail)"
                )
            }
        }.start()
    }

    /** Header HTTP tidak aman buat newline / non-ASCII: rapikan judul task. */
    private fun headerSafe(title: String): String =
        title.replace(Regex("[\\r\\n]+"), " ")
            .filter { it.code in 32..126 }
            .trim()
            .take(100)
            .ifEmpty { "Data Task" }

    private fun recordResult(
        context: Context, action: String, title: String, ok: Boolean, detail: String,
        internal: Boolean
    ) {
        val now = System.currentTimeMillis()
        val jam = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
        val tanggal = SimpleDateFormat("d MMM yyyy HH:mm", Locale("id", "ID")).format(Date(now))
        val tag = when (action) {
            "save" -> "[SAVE]"
            "delete" -> "[DEL]"
            "manual" -> "[MANUAL]"
            else -> "[EDIT]"
        }
        val mark = if (internal) "INT" else "TG"
        val entry = "$jam $tag $title · ${if (ok) "$mark ✓" else "$mark ✗ ($detail)"}"
        val prefs = prefs(context)
        val oldLog = prefs.getString(PREF_LOG, "") ?: ""
        val log = (listOf(entry) + oldLog.lines().filter { it.isNotBlank() })
            .take(MAX_LOG).joinToString("\n")
        prefs.edit()
            .putString(PREF_LAST, "$tanggal · ${if (ok) (if (internal) "tersimpan di penyimpanan internal" else "terkirim ke Telegram") else "gagal ($detail)"}")
            .putString(PREF_LOG, log)
            .apply()
    }

    private fun toast(context: Context, msg: String) {
        mainHandler.post { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    }
}
