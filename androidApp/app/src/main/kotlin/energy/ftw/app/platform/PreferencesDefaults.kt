package energy.ftw.app.platform

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import energy.ftw.kit.store.Defaults

/**
 * [Defaults] in the app's shared preferences: plain words kept on this
 * phone, as the iPhone keeps them in `UserDefaults`. The look and FTW
 * Cloud's answers live here; nothing secret does.
 */
class PreferencesDefaults(private val prefs: SharedPreferences) : Defaults {
    override fun string(key: String): String? = prefs.getString(key, null)

    override fun set(key: String, value: String) {
        prefs.edit { putString(key, value) }
    }

    override fun remove(key: String) {
        prefs.edit { remove(key) }
    }

    companion object {
        /** The app's one file of preferences. */
        fun of(context: Context): PreferencesDefaults =
            PreferencesDefaults(context.applicationContext.getSharedPreferences("ftw", Context.MODE_PRIVATE))
    }
}
