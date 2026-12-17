package dev.fingertip.service

import android.accessibilityservice.AccessibilityService
import android.app.AlertDialog
import android.app.KeyguardManager
import android.graphics.Bitmap
import android.view.WindowManager
import android.widget.ImageView
import dev.fingertip.R
import dev.fingertip.data.AgentState
import dev.fingertip.data.ErrorCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** The runner rejects incoming commands while the owner decides. */
internal class PhoneApproval(private val service: AccessibilityService) {
    private val _showing = MutableStateFlow(false)
    val showing = _showing.asStateFlow()

    suspend fun request(app: String, action: String, image: Bitmap? = null) {
        val answer = CompletableDeferred<Boolean>()
        val prompt = AlertDialog.Builder(service, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(if (image == null) R.string.review_title else R.string.review_screenshot_title)
            .setMessage(if (image == null) service.getString(R.string.review_message, app, action) else action)
            .setNegativeButton(R.string.review_deny) { _, _ -> answer.complete(false) }
            .setPositiveButton(if (image == null) R.string.review_allow else R.string.review_allow_session) { _, _ -> answer.complete(true) }
            .setOnCancelListener { answer.complete(false) }
        if (image != null) {
            prompt.setView(ImageView(service).apply {
                adjustViewBounds = true
                maxHeight = service.resources.displayMetrics.heightPixels / 2
                setImageBitmap(image)
            })
        }
        val dialog = prompt.create()
        val window = checkNotNull(dialog.window)
        window.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val keyguard = service.getSystemService(KeyguardManager::class.java)
        val approved = try {
            dialog.show()
            _showing.value = true
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).filterTouchesWhenObscured = true
            withTimeoutOrNull(10_000) {
                while (!answer.isCompleted) {
                    if (keyguard.isKeyguardLocked || AgentState.control.working.value == null) return@withTimeoutOrNull false
                    delay(100)
                }
                answer.await()
            }
        } finally {
            _showing.value = false
            dialog.dismiss()
        }
        if (approved != true) throw CommandException(ErrorCode.DECLINED, "No approval was given on the phone.")
        // Let the original app regain focus. The caller must revalidate its window and target.
        delay(150)
    }
}
