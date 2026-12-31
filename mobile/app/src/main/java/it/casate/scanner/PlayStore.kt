package it.casate.scanner

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * The build for Google Play (build type «play»): the store installs the updates, the app never downloads or installs an
 * APK by itself (Play policy) and has no permission to do it. No «Aggiornamento obbligatorio» either: a new version may
 * wait for Google's review, and until then a blocked scanner would have nothing to install.
 */
object PlayStore {
    fun build(ctx: Context) = ctx.resources.getBoolean(R.bool.from_play)

    /** The app's page on Google Play («Aggiorna» is there when there is a newer version). */
    fun open(ctx: Context): Boolean =
        view(ctx, "market://details?id=" + ctx.packageName) ||
            view(ctx, "https://play.google.com/store/apps/details?id=" + ctx.packageName)

    /** The privacy notice of the app: Google Play wants it reachable inside the app too. */
    fun privacy(ctx: Context) = view(ctx, Api.DEFAULT_URL + "/privacy/app")

    private fun view(ctx: Context, url: String) = runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
}
