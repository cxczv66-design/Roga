package com.example.data.auth

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AccentPalette
import com.example.model.BackgroundStyle
import com.example.model.ExecutionMode
import com.example.model.GitHubUser
import com.example.model.ThemeMode
import com.example.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.studioDataStore by preferencesDataStore(name = "smart_code_studio_local")

data class GitHubSessionState(
    val accessToken: String = "",
    val user: GitHubUser? = null,
) {
    val connected: Boolean get() = accessToken.isNotBlank() && user != null && user.login.isNotBlank()
}

data class LocalAppearanceState(
    val backgroundStyle: BackgroundStyle = BackgroundStyle.GRADIENT,
    val customBackgroundUri: String = "",
)

/**
 * Stores GitHub OAuth session independently from Google Identity (never auto-links accounts)
 * and stores local appearance + fallback preferences in DataStore.
 */
class GitHubAuthStorage(context: Context) {
    private val appContext = context.applicationContext

    private object Keys {
        val GH_TOKEN = stringPreferencesKey("gh_access_token")
        val GH_USER_ID = longPreferencesKey("gh_user_id")
        val GH_LOGIN = stringPreferencesKey("gh_login")
        val GH_NAME = stringPreferencesKey("gh_name")
        val GH_AVATAR = stringPreferencesKey("gh_avatar_url")
        val GH_EMAIL = stringPreferencesKey("gh_primary_email")
        val OAUTH_STATE = stringPreferencesKey("gh_pending_oauth_state")
        val BG_STYLE = stringPreferencesKey("ui_bg_style")
        val BG_IMAGE_URI = stringPreferencesKey("ui_bg_image_uri")

        val PREF_MODEL = stringPreferencesKey("pref_selected_model")
        val PREF_EXECUTION_MODE = stringPreferencesKey("pref_execution_mode")
        val PREF_DIRECT_WRITE = booleanPreferencesKey("pref_direct_write")
        val PREF_GOOGLE_SEARCH = booleanPreferencesKey("pref_google_search")
        val PREF_THEME_MODE = stringPreferencesKey("pref_theme_mode")
        val PREF_ACCENT_PALETTE = stringPreferencesKey("pref_accent_palette")
        val PREF_WORKER_URL = stringPreferencesKey("pref_worker_base_url")
        val PREF_GITHUB_CLIENT_ID = stringPreferencesKey("pref_github_client_id")
    }

    val githubSessionFlow: Flow<GitHubSessionState> = appContext.studioDataStore.data.map { prefs ->
        val token = prefs[Keys.GH_TOKEN].orEmpty()
        val login = prefs[Keys.GH_LOGIN].orEmpty()
        if (token.isBlank() || login.isBlank()) {
            GitHubSessionState()
        } else {
            GitHubSessionState(
                accessToken = token,
                user = GitHubUser(
                    id = prefs[Keys.GH_USER_ID] ?: 0L,
                    login = login,
                    name = prefs[Keys.GH_NAME].orEmpty(),
                    avatarUrl = prefs[Keys.GH_AVATAR].orEmpty(),
                    email = prefs[Keys.GH_EMAIL].orEmpty(),
                ),
            )
        }
    }

    val appearanceFlow: Flow<LocalAppearanceState> = appContext.studioDataStore.data.map { prefs ->
        val styleRaw = prefs[Keys.BG_STYLE] ?: BackgroundStyle.GRADIENT.name
        val style = enumValues<BackgroundStyle>().firstOrNull { it.name == styleRaw }
            ?: BackgroundStyle.GRADIENT
        LocalAppearanceState(
            backgroundStyle = style,
            customBackgroundUri = prefs[Keys.BG_IMAGE_URI].orEmpty(),
        )
    }

    val preferencesFlow: Flow<UserPreferences> = appContext.studioDataStore.data.map { prefs ->
        UserPreferences(
            selectedModel = prefs[Keys.PREF_MODEL] ?: UserPreferences.DEFAULT_MODEL_ID,
            executionMode = prefs[Keys.PREF_EXECUTION_MODE] ?: ExecutionMode.PROPOSE.name,
            directWriteEnabled = prefs[Keys.PREF_DIRECT_WRITE] ?: false,
            googleSearchEnabled = prefs[Keys.PREF_GOOGLE_SEARCH] ?: true,
            themeMode = prefs[Keys.PREF_THEME_MODE] ?: ThemeMode.DARK.name,
            accentPalette = prefs[Keys.PREF_ACCENT_PALETTE] ?: AccentPalette.SAPPHIRE.name,
            workerBaseUrl = prefs[Keys.PREF_WORKER_URL].orEmpty(),
            githubClientId = prefs[Keys.PREF_GITHUB_CLIENT_ID].orEmpty(),
        )
    }

    suspend fun savePendingOAuthState(state: String) {
        appContext.studioDataStore.edit { prefs ->
            prefs[Keys.OAUTH_STATE] = state
        }
    }

    suspend fun getPendingOAuthState(): String {
        var result = ""
        appContext.studioDataStore.edit { prefs ->
            result = prefs[Keys.OAUTH_STATE].orEmpty()
        }
        return result
    }

    suspend fun saveGitHubSession(accessToken: String, user: GitHubUser) {
        appContext.studioDataStore.edit { prefs ->
            prefs[Keys.GH_TOKEN] = accessToken
            prefs[Keys.GH_USER_ID] = user.id
            prefs[Keys.GH_LOGIN] = user.login
            prefs[Keys.GH_NAME] = user.name
            prefs[Keys.GH_AVATAR] = user.avatarUrl
            prefs[Keys.GH_EMAIL] = user.email
            prefs.remove(Keys.OAUTH_STATE)
        }
    }

    suspend fun clearGitHubSession() {
        appContext.studioDataStore.edit { prefs ->
            prefs.remove(Keys.GH_TOKEN)
            prefs.remove(Keys.GH_USER_ID)
            prefs.remove(Keys.GH_LOGIN)
            prefs.remove(Keys.GH_NAME)
            prefs.remove(Keys.GH_AVATAR)
            prefs.remove(Keys.GH_EMAIL)
            prefs.remove(Keys.OAUTH_STATE)
        }
    }

    suspend fun saveAppearance(style: BackgroundStyle, customUri: String) {
        appContext.studioDataStore.edit { prefs ->
            prefs[Keys.BG_STYLE] = style.name
            prefs[Keys.BG_IMAGE_URI] = customUri
        }
    }

    suspend fun savePreferences(userPrefs: UserPreferences) {
        appContext.studioDataStore.edit { prefs ->
            prefs[Keys.PREF_MODEL] = userPrefs.selectedModel
            prefs[Keys.PREF_EXECUTION_MODE] = userPrefs.executionMode
            prefs[Keys.PREF_DIRECT_WRITE] = userPrefs.directWriteEnabled
            prefs[Keys.PREF_GOOGLE_SEARCH] = userPrefs.googleSearchEnabled
            prefs[Keys.PREF_THEME_MODE] = userPrefs.themeMode
            prefs[Keys.PREF_ACCENT_PALETTE] = userPrefs.accentPalette
            prefs[Keys.PREF_WORKER_URL] = userPrefs.workerBaseUrl
            prefs[Keys.PREF_GITHUB_CLIENT_ID] = userPrefs.githubClientId
        }
    }
}
