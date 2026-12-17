package com.example.lutielog.ui.theme

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Typography as MaterialTypography
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.core.content.edit
import com.example.lutielog.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** The home screen owns the workout action and supplies its current labels to the poster. */
data class HomePosterContent(
    val actionLabel: String,
    val detail: String,
    @param:DrawableRes val artwork: Int?,
    val lastWorkout: HomePosterRecap? = null,
    val inProgress: Boolean = false,
    val planTitle: String? = null,
)

data class HomePosterRecap(val title: String, val date: String, val summary: String)

enum class HomeButtonStyle { Wide, Compact }

/** id is a stable storage key. Display names and resources may change independently. */
data class WorkoutTheme(
    val id: String,
    val displayName: String,
    val lightColors: ColorScheme,
    val darkColors: ColorScheme,
    val swatch: Color = lightColors.primary,
    val typography: MaterialTypography = Typography,
    @param:DrawableRes val homeArtwork: Int? = null,
    val homeGradientEnd: Color? = null,
    val homePoster: (@Composable (HomePosterContent) -> Unit)? = null,
    val preferredDark: Boolean? = null,
    val homeButtonStyle: HomeButtonStyle? = null,
) {
    fun useDarkColors(systemDark: Boolean, followSystem: Boolean): Boolean =
        if (followSystem) systemDark else preferredDark ?: systemDark
}

interface ThemeController {
    val availableThemes: List<WorkoutTheme>
    val activeTheme: StateFlow<WorkoutTheme>
    val followSystem: StateFlow<Boolean>
    fun setFollowSystem(enabled: Boolean)

    /** An unknown id returns false and leaves the current selection intact. */
    fun selectTheme(id: String): Boolean
}

internal class StoredThemeController(
    themes: List<WorkoutTheme>,
    savedId: String?,
    followSystemInitially: Boolean = false,
    private val saveFollowSystem: (Boolean) -> Unit = {},
    private val saveId: (String) -> Unit,
) : ThemeController {
    override val availableThemes = themes.toList()
    private val byId = availableThemes.associateBy { it.id }

    init {
        require(byId.size == themes.size && byId.keys.none { it.isBlank() }) {
            "Theme IDs must be nonblank and unique"
        }
        require(ClassicTheme.id in byId) { "The default theme must be registered" }
    }

    private val selected = MutableStateFlow(savedId?.let(byId::get) ?: byId.getValue(ClassicTheme.id))
    override val activeTheme = selected.asStateFlow()
    private val systemPreference = MutableStateFlow(followSystemInitially)
    override val followSystem = systemPreference.asStateFlow()

    @Synchronized
    override fun setFollowSystem(enabled: Boolean) {
        if (systemPreference.value == enabled) return
        saveFollowSystem(enabled)
        systemPreference.value = enabled
    }

    @Synchronized
    override fun selectTheme(id: String): Boolean {
        val theme = byId[id] ?: return false
        if (selected.value.id != id) {
            saveId(id)
            selected.value = theme
        }
        return true
    }
}

/** Supply additional poster/font combinations here when registering future themes. */
fun createThemeController(context: Context, extraThemes: List<WorkoutTheme> = emptyList()): ThemeController {
    val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    val finishes = context.resources.openRawResource(R.raw.handset_finishes)
        .bufferedReader(Charsets.UTF_8).use { JSONArray(it.readText()) }
    val themes = buildList {
        add(ClassicTheme)
        for (i in 0 until finishes.length()) {
            val row = finishes.getJSONObject(i)
            val light = row.getJSONObject("light")
            add(WorkoutTheme(
                id = row.getString("id"),
                displayName = row.getString("name"),
                swatch = row.color("swatch"),
                lightColors = light.scheme(lightColorScheme(), light),
                darkColors = row.getJSONObject("dark").scheme(darkColorScheme(), light),
                homeArtwork = R.drawable.handset_chalk_grip,
                homePoster = { content -> HandsetHomePoster(content) },
                preferredDark = when (row.getString("preferred")) {
                    "dark" -> true
                    "light" -> false
                    else -> error("Unknown preferred appearance for " + row.getString("id"))
                },
                homeButtonStyle = if (row.optBoolean("compactAction")) HomeButtonStyle.Compact else HomeButtonStyle.Wide,
            ))
        }
        addAll(extraThemes)
    }
    return StoredThemeController(
        themes, prefs.all["theme_id"] as? String,
        followSystemInitially = prefs.getBoolean("follow_system", false),
        saveFollowSystem = { enabled -> prefs.edit { putBoolean("follow_system", enabled) } },
        saveId = { id -> prefs.edit { putString("theme_id", id) } },
    )
}

private fun JSONObject.color(key: String) = Color(android.graphics.Color.parseColor(getString(key)))

private fun JSONObject.scheme(base: ColorScheme, light: JSONObject): ColorScheme {
    val action = color("action")
    val onAction = color("onAction")
    val canvas = color("canvas")
    val surface = color("surface")
    val ink = color("ink")
    val muted = color("muted")
    val line = color("line")
    val tint = lerp(surface, action, 0.14f)
    val fixed = light.color("surface")
    val fixedDim = light.color("line")
    val onFixed = light.color("ink")
    return base.copy(
        primary = action, onPrimary = onAction,
        primaryContainer = tint, onPrimaryContainer = ink,
        secondary = action, onSecondary = onAction,
        secondaryContainer = tint, onSecondaryContainer = ink,
        tertiary = muted, onTertiary = surface,
        tertiaryContainer = tint, onTertiaryContainer = ink,
        primaryFixed = fixed, primaryFixedDim = fixedDim, onPrimaryFixed = onFixed, onPrimaryFixedVariant = onFixed,
        secondaryFixed = fixed, secondaryFixedDim = fixedDim, onSecondaryFixed = onFixed, onSecondaryFixedVariant = onFixed,
        tertiaryFixed = fixed, tertiaryFixedDim = fixedDim, onTertiaryFixed = onFixed, onTertiaryFixedVariant = onFixed,
        background = canvas, onBackground = ink,
        surface = surface, onSurface = ink,
        surfaceVariant = canvas, onSurfaceVariant = muted,
        surfaceTint = action, surfaceBright = surface, surfaceDim = canvas,
        surfaceContainerLowest = surface, surfaceContainerLow = lerp(surface, canvas, 0.25f),
        surfaceContainer = lerp(surface, canvas, 0.5f),
        surfaceContainerHigh = lerp(surface, canvas, 0.75f), surfaceContainerHighest = canvas,
        inverseSurface = ink, inverseOnSurface = surface, inversePrimary = surface,
        outline = muted, outlineVariant = line,
    )
}
