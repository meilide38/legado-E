package io.legado.app.countdown.ui

import android.content.Intent
import android.os.Bundle
import io.legado.app.ui.config.ConfigActivity
import io.legado.app.ui.config.ConfigTag

/**
 * Compatibility entry point. WebDAV credentials are configured once in the reader app.
 */
class WebDavSettingsActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(
            Intent(this, ConfigActivity::class.java)
                .putExtra("configTag", ConfigTag.BACKUP_CONFIG),
        )
        finish()
    }
}
