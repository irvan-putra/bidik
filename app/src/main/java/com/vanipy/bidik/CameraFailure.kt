package com.vanipy.bidik

import android.content.Context

/**
 * The one line the camera paths write when something goes wrong: the
 * diagnostics entry, with the failure's category rather than its message, so
 * the export says what kind of failure it was without carrying text from the
 * framework.
 *
 * It lives here because the catch that calls it is a framework callback's
 * catch: on a phone it runs when the camera service refuses a request, and no
 * test can make the shadowed device or session refuse one. The body is worth
 * proving on its own, so it is a function a test can call, and the catch keeps
 * only the call.
 */
internal fun logCameraFailure(context: Context, e: Exception) {
    DiagLog.log(context, "camera", "failed", detail = "category=" + DiagLog.errorCategory(e))
}
