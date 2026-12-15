// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.billing

import android.app.Activity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.huntingdog.core.entitlement.BillingStateKind
import com.huntingdog.core.entitlement.BillingUiSnapshot
import com.huntingdog.core.entitlement.TrialKind
import com.huntingdog.ui.FieldViewModel
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

/**
 * What the billing section leads with (field audit HD-42). A purchase state
 * always wins over trial messaging: a paid snapshot must never sit next to a
 * "start a trial" invitation, and a pending purchase must not offer a second
 * purchase.
 */
internal enum class BillingFocus { PURCHASED, PENDING, PURCHASING, TRIAL_AND_UPGRADE }

internal fun billingFocus(ui: BillingUiSnapshot): BillingFocus = when {
    ui.entitled && ui.billingKind == BillingStateKind.ENTITLED -> BillingFocus.PURCHASED
    ui.billingKind == BillingStateKind.PENDING -> BillingFocus.PENDING
    ui.billingKind == BillingStateKind.PURCHASING -> BillingFocus.PURCHASING
    else -> BillingFocus.TRIAL_AND_UPGRADE
}

/** True only when no purchase is in flight or owned - the trial invite's gate. */
internal fun showsTrialInvitation(ui: BillingUiSnapshot): Boolean =
    billingFocus(ui) == BillingFocus.TRIAL_AND_UPGRADE && ui.trialKind == TrialKind.NEVER_STARTED

/** True only when buying Pro is a valid next step. */
internal fun showsUpgradeAction(ui: BillingUiSnapshot): Boolean =
    billingFocus(ui) == BillingFocus.TRIAL_AND_UPGRADE

@Composable
fun BillingUpgradeSection(model: FieldViewModel, ui: BillingUiSnapshot) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth()) {
        Text("Edition & billing", style = MaterialTheme.typography.titleMedium)
        when (billingFocus(ui)) {
            BillingFocus.PURCHASED -> {
                Text("Pro unlocked via Play purchase. Thank you.")
            }
            BillingFocus.PENDING -> {
                Text("Purchase pending approval. Pro unlocks when the store confirms it.")
                RestorePurchases(model)
            }
            BillingFocus.PURCHASING -> {
                Text("Purchase in progress...")
            }
            BillingFocus.TRIAL_AND_UPGRADE -> {
                when (ui.trialKind) {
                    TrialKind.NEVER_STARTED -> {
                        Text("Free edition. Start a 7-day free trial to unlock Pro features offline.")
                        Button(onClick = { model.startFreeTrial() }) {
                            Text("Start 7-day free trial")
                        }
                    }
                    TrialKind.ACTIVE -> {
                        val days = ui.trialRemainingMs?.let {
                            ceil(it.toDouble() / TimeUnit.DAYS.toMillis(1)).toLong()
                        }
                        Text(
                            if (days != null) "Free trial active: $days day(s) remaining."
                            else "Free trial active."
                        )
                    }
                    TrialKind.EXPIRED -> Text("Free trial expired.")
                    TrialKind.TAMPERED_OR_EXPIRED -> Text(
                        "Trial expired or device clock tampering detected.",
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Button(
                    enabled = ui.billingKind == BillingStateKind.READY,
                    onClick = { model.purchasePro(context as? Activity ?: context) }
                ) {
                    Text(
                        if (ui.priceText != null) "Upgrade to Pro - ${ui.priceText}"
                        else "Upgrade to Pro"
                    )
                }
                when (ui.billingKind) {
                    BillingStateKind.UNAVAILABLE ->
                        Text("Play Billing unavailable on this device or offline. The trial works offline; a purchase needs the store.")
                    BillingStateKind.ERROR -> ui.errorReason?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                    else -> ui.errorReason?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
                RestorePurchases(model)
            }
        }
    }
}

@Composable
private fun RestorePurchases(model: FieldViewModel) {
    TextButton(onClick = { model.restorePurchases() }) {
        Text("Restore purchases")
    }
}
