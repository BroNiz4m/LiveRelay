package app.liverelay.android

import android.content.Context
import app.liverelay.connector.Endpoints

/** Release builds always talk to TikTok; there is no switch. */
@Suppress("UNUSED_PARAMETER") internal fun endpoints(c: Context) = Endpoints()
