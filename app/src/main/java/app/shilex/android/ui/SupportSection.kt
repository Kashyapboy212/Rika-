package app.shilex.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import app.shilex.android.Branding
import java.net.URLEncoder

/**
 * Settings → Support: the app is free, open source, with no ads or tracking, and people who
 * like it can chip in by UPI. Nothing is sent anywhere by the app: the button only opens the
 * user's own UPI app (they choose the amount and confirm there), or copies the UPI ID.
 */
object Support {
    /** The developer's UPI ID and the name UPI apps show. Empty hides the section. */
    const val UPI_ID = ""
    const val UPI_NAME = ""

    /** A standard UPI payment link with no amount, so the user picks it in their UPI app. */
    fun upiLink(id: String, name: String): String =
        "upi://pay?pa=${enc(id.trim())}&pn=${enc(name.trim())}&cu=INR&tn=${enc("Support ${Branding.ASSISTANT_NAME}")}"

    private fun enc(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
}

@Composable
fun SupportSection() {
    // GitHub APK only: Play doesn't allow pointing to payments outside Google Play billing.
    if (Support.UPI_ID.isBlank() || app.shilex.android.store.Store.ADS) return
    val context = LocalContext.current
    Section("Support ${Branding.ASSISTANT_NAME}") {
        InfoRow(
            "Free, open source, no ads, no tracking",
            "If ${Branding.ASSISTANT_NAME} helps you, you can support its development by UPI. Any amount, totally optional.",
        )
        InfoRow("UPI", Support.UPI_ID) {
            Row {
                TextButton(onClick = { copy(context, Support.UPI_ID) }) { Text("Copy") }
                TextButton(onClick = { pay(context) }) { Text("Pay") }
            }
        }
    }
}

private fun pay(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(Support.upiLink(Support.UPI_ID, Support.UPI_NAME)))
    val chooser = Intent.createChooser(intent, "Pay with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(chooser) }.onFailure {
        copy(context, Support.UPI_ID)
        Toast.makeText(context, "No UPI app found. UPI ID copied.", Toast.LENGTH_LONG).show()
    }
}

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("UPI ID", text))
    Toast.makeText(context, "UPI ID copied", Toast.LENGTH_SHORT).show()
}
