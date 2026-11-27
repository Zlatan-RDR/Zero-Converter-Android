package com.zerofoundry.zeroconverter.data

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class LocaleOption(
    val code: String,
    val nativeName: String,
)

val SUPPORTED_LOCALES = listOf(
    LocaleOption("system", "System"),
    LocaleOption("en", "English"),
    LocaleOption("tr", "Türkçe"),
    LocaleOption("de", "Deutsch"),
    LocaleOption("es", "Español"),
    LocaleOption("fr", "Français"),
    LocaleOption("pt-BR", "Português (Brasil)"),
    LocaleOption("ja", "日本語"),
    LocaleOption("ko", "한국어"),
    LocaleOption("zh-CN", "简体中文"),
    LocaleOption("ru", "Русский"),
    LocaleOption("hi", "हिन्दी"),
    LocaleOption("ar", "العربية"),
)

data class AppPreferences(
    val languageCode: String = "system",
    val keepOriginal: Boolean = true,
    val overwriteExisting: Boolean = false,
    val outputTreeUri: String? = null,
    val autoUpdateCheck: Boolean = true,
    val folderWatchEnabled: Boolean = false,
    val watchedFolderPath: String? = null,
    val extraWatchFolders: Set<String> = emptySet(),
    val excludedWatchFolders: Set<String> = emptySet(),
    val preferMedia3Video: Boolean = true,
) {
    fun effectiveWatchFolders(): List<String> {
        val defaults = defaultPhoneWatchFolders().filterNot { it in excludedWatchFolders }
        val custom = extraWatchFolders.filter { it.isNotBlank() }
        val legacySingle = watchedFolderPath?.takeIf { it.isNotBlank() }
        return (defaults + custom + listOfNotNull(legacySingle)).distinct()
    }
}

fun defaultPhoneWatchFolders(): List<String> {
    val root = Environment.getExternalStorageDirectory()
    val dirs = listOf(
        Environment.DIRECTORY_DOWNLOADS,
        Environment.DIRECTORY_PICTURES,
        Environment.DIRECTORY_DCIM,
        Environment.DIRECTORY_DOCUMENTS,
        Environment.DIRECTORY_MOVIES,
        Environment.DIRECTORY_MUSIC,
    )
    return dirs.map { File(root, it).absolutePath }
}

class AppSettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("zeroconverter_prefs", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppPreferences> = _state.asStateFlow()

    /** Reads the latest SharedPreferences values live across services/ViewModels. */
    fun currentPreferences(): AppPreferences {
        val fresh = load()
        _state.value = fresh
        return fresh
    }

    private fun load(): AppPreferences = AppPreferences(
        languageCode = prefs.getString(KEY_LANGUAGE, "system") ?: "system",
        keepOriginal = prefs.getBoolean(KEY_KEEP_ORIGINAL, true),
        overwriteExisting = prefs.getBoolean(KEY_OVERWRITE, false),
        outputTreeUri = prefs.getString(KEY_OUTPUT_TREE_URI, null),
        autoUpdateCheck = prefs.getBoolean(KEY_AUTO_UPDATE, true),
        folderWatchEnabled = prefs.getBoolean(KEY_WATCH_ENABLED, false),
        watchedFolderPath = prefs.getString(KEY_WATCHED_FOLDER, null),
        extraWatchFolders = prefs.getStringSet(KEY_EXTRA_WATCH_FOLDERS, emptySet())?.toSet() ?: emptySet(),
        excludedWatchFolders = prefs.getStringSet(KEY_EXCLUDED_WATCH_FOLDERS, emptySet())?.toSet() ?: emptySet(),
        preferMedia3Video = prefs.getBoolean(KEY_PREFER_MEDIA3, true),
    )

    fun setLanguage(code: String) {
        prefs.edit().putString(KEY_LANGUAGE, code).apply()
        _state.value = _state.value.copy(languageCode = code)
        applyLocale(code)
    }

    fun applySavedLocale() {
        applyLocale(_state.value.languageCode)
    }

    private fun applyLocale(code: String) {
        val localeList = if (code == "system") {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(code)
        }
        AppCompatDelegate.setApplicationLocales(localeList)
    }

    fun setKeepOriginal(keep: Boolean) {
        prefs.edit().putBoolean(KEY_KEEP_ORIGINAL, keep).apply()
        _state.value = _state.value.copy(keepOriginal = keep)
    }

    fun setOverwriteExisting(overwrite: Boolean) {
        prefs.edit().putBoolean(KEY_OVERWRITE, overwrite).apply()
        _state.value = _state.value.copy(overwriteExisting = overwrite)
    }

    fun setOutputTreeUri(uri: String?) {
        prefs.edit().putString(KEY_OUTPUT_TREE_URI, uri).apply()
        _state.value = _state.value.copy(outputTreeUri = uri)
    }

    fun setAutoUpdateCheck(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_UPDATE, enabled).apply()
        _state.value = _state.value.copy(autoUpdateCheck = enabled)
    }

    fun setFolderWatch(enabled: Boolean, folderPath: String? = _state.value.watchedFolderPath) {
        prefs.edit()
            .putBoolean(KEY_WATCH_ENABLED, enabled)
            .putString(KEY_WATCHED_FOLDER, folderPath)
            .apply()
        _state.value = _state.value.copy(
            folderWatchEnabled = enabled,
            watchedFolderPath = folderPath,
        )
    }

    fun addExtraWatchFolder(folderPath: String) {
        val next = _state.value.extraWatchFolders + folderPath
        prefs.edit().putStringSet(KEY_EXTRA_WATCH_FOLDERS, next).apply()
        _state.value = _state.value.copy(extraWatchFolders = next)
    }

    fun removeExtraWatchFolder(folderPath: String) {
        val next = _state.value.extraWatchFolders - folderPath
        prefs.edit().putStringSet(KEY_EXTRA_WATCH_FOLDERS, next).apply()
        _state.value = _state.value.copy(extraWatchFolders = next)
    }

    fun toggleDefaultFolderExcluded(folderPath: String, excluded: Boolean) {
        val next = if (excluded) {
            _state.value.excludedWatchFolders + folderPath
        } else {
            _state.value.excludedWatchFolders - folderPath
        }
        prefs.edit().putStringSet(KEY_EXCLUDED_WATCH_FOLDERS, next).apply()
        _state.value = _state.value.copy(excludedWatchFolders = next)
    }

    fun setPreferMedia3Video(preferMedia3: Boolean) {
        prefs.edit().putBoolean(KEY_PREFER_MEDIA3, preferMedia3).apply()
        _state.value = _state.value.copy(preferMedia3Video = preferMedia3)
    }

    companion object {
        private const val KEY_LANGUAGE = "language_code"
        private const val KEY_KEEP_ORIGINAL = "keep_original"
        private const val KEY_OVERWRITE = "overwrite_existing"
        private const val KEY_OUTPUT_TREE_URI = "output_tree_uri"
        private const val KEY_AUTO_UPDATE = "auto_update_check"
        private const val KEY_WATCH_ENABLED = "folder_watch_enabled"
        private const val KEY_WATCHED_FOLDER = "watched_folder_path"
        private const val KEY_EXTRA_WATCH_FOLDERS = "extra_watch_folders"
        private const val KEY_EXCLUDED_WATCH_FOLDERS = "excluded_watch_folders"
        private const val KEY_PREFER_MEDIA3 = "prefer_media3_video"

        fun hasAllFilesAccess(): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                true
            }

        fun isIgnoringBatteryOptimizations(context: Context): Boolean {
            val pm = context.getSystemService(PowerManager::class.java) ?: return true
            return pm.isIgnoringBatteryOptimizations(context.packageName)
        }
    }
}
