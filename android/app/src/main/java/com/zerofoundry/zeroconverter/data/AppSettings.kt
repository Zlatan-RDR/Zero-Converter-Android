package com.zerofoundry.zeroconverter.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import com.zerofoundry.zeroconverter.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class LocaleOption(
    val code: String,
    val nativeName: String,
)

data class ConversionPreset(
    val id: String,
    val name: String,
    val targetFormat: String,
    val maxEdge: Int? = null,
    val quality: Int = 90,
    val isBuiltIn: Boolean = false,
)

object PresetStore {
    fun builtInPresets(context: Context): List<ConversionPreset> = listOf(
        ConversionPreset(
            id = "builtin_whatsapp",
            name = context.getString(R.string.preset_whatsapp),
            targetFormat = "webp",
            maxEdge = 1280,
            quality = 80,
            isBuiltIn = true,
        ),
        ConversionPreset(
            id = "builtin_telegram",
            name = context.getString(R.string.preset_telegram),
            targetFormat = "webp",
            maxEdge = 512,
            quality = 85,
            isBuiltIn = true,
        ),
        ConversionPreset(
            id = "builtin_mp3",
            name = context.getString(R.string.preset_mp3),
            targetFormat = "mp3",
            maxEdge = null,
            quality = 90,
            isBuiltIn = true,
        ),
        ConversionPreset(
            id = "builtin_gif",
            name = context.getString(R.string.preset_gif),
            targetFormat = "gif",
            maxEdge = null,
            quality = 80,
            isBuiltIn = true,
        ),
    )

    fun encodeCustomPresets(presets: List<ConversionPreset>): String {
        val arr = JSONArray()
        for (p in presets) {
            if (p.isBuiltIn) continue
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("target_format", p.targetFormat)
                    if (p.maxEdge != null) put("max_edge", p.maxEdge) else put("max_edge", JSONObject.NULL)
                    put("quality", p.quality)
                },
            )
        }
        return arr.toString()
    }

    fun decodeCustomPresets(rawJson: String?): List<ConversionPreset> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(rawJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val name = o.optString("name").trim()
                    val target = o.optString("target_format").trim().lowercase()
                    if (name.isEmpty() || target.isEmpty()) continue
                    val id = o.optString("id").ifBlank { UUID.randomUUID().toString() }
                    val edge = if (o.isNull("max_edge")) null else o.optInt("max_edge").takeIf { it > 0 }
                    val quality = o.optInt("quality", 90).coerceIn(1, 100)
                    add(
                        ConversionPreset(
                            id = id,
                            name = name,
                            targetFormat = target,
                            maxEdge = edge,
                            quality = quality,
                            isBuiltIn = false,
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}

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
    val onboardingCompleted: Boolean = false,
    val customPresets: List<ConversionPreset> = emptyList(),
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
        onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_DONE, false),
        customPresets = PresetStore.decodeCustomPresets(prefs.getString(KEY_CUSTOM_PRESETS, null)),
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

    fun setOnboardingCompleted(completed: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_DONE, completed).apply()
        _state.value = _state.value.copy(onboardingCompleted = completed)
    }

    fun addCustomPreset(preset: ConversionPreset) {
        val next = _state.value.customPresets.filterNot { it.id == preset.id } +
            preset.copy(isBuiltIn = false)
        prefs.edit().putString(KEY_CUSTOM_PRESETS, PresetStore.encodeCustomPresets(next)).apply()
        _state.value = _state.value.copy(customPresets = next)
    }

    fun removeCustomPreset(presetId: String) {
        val next = _state.value.customPresets.filterNot { it.id == presetId }
        prefs.edit().putString(KEY_CUSTOM_PRESETS, PresetStore.encodeCustomPresets(next)).apply()
        _state.value = _state.value.copy(customPresets = next)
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
        private const val KEY_ONBOARDING_DONE = "onboarding_completed"
        private const val KEY_CUSTOM_PRESETS = "custom_presets_json"

        fun hasNotificationPermission(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }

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
