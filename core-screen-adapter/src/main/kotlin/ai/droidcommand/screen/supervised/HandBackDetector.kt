package ai.droidcommand.screen.supervised

/**
 * Screens the owner must handle themselves. Runs on every dump, before a
 * model proposal is shown, and again on the proposed tap/type.
 */
object HandBackDetector {
    data class Finding(val reason: String)

    private val OTP = Regex(
        """\b(otp|2fa|two[-\s]?factor|verification code|authenticator|one[-\s]?time (pass)?code)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val CAPTCHA = Regex("""\b(captcha|recaptcha|hcaptcha|i'?m not a robot)\b""", RegexOption.IGNORE_CASE)
    private val PAYMENT = Regex(
        """\b(checkout|payment|pay now|order total|billing|bank(ing)?|cvv|cvc|card number|credit card|debit card|iban|sort code)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val LOGIN = Regex("""\b(password|passcode|passphrase|pin code|current password|new password)\b""", RegexOption.IGNORE_CASE)
    private val PERMISSION = Regex(
        """\b(wants to|allow .+ to|while using the app|only this time|don'?t allow)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val SETTINGS_PACKAGES = setOf(
        "com.android.settings",
        "com.android.systemui",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
    )

    fun inspect(observation: ScreenObservation): Finding? {
        val pkg = observation.packageName
        if (ExcludedPackages.isCompanion(pkg)) {
            return Finding("This app is excluded. Do this step yourself.")
        }
        if (ExcludedPackages.isOwnApp(pkg) && looksLikeOwnCard(observation)) {
            return Finding("Refusing to control this app's own approval cards. Do this step yourself.")
        }
        if (pkg in SETTINGS_PACKAGES || pkg.endsWith(".permissioncontroller") || pkg.endsWith(".packageinstaller")) {
            return Finding("This looks like a system settings or permission screen. Do this step yourself.")
        }
        if (observation.truncated) {
            return Finding("The screen dump was incomplete, so nothing will be tapped. Do this step yourself.")
        }
        if (observation.elements.any { it.password }) {
            return Finding("A password field is on screen. Do this step yourself. This app never types passwords.")
        }
        val blob = blob(observation)
        when {
            OTP.containsMatchIn(blob) -> return Finding("This looks like a sign-in code or 2FA screen. Do this step yourself.")
            CAPTCHA.containsMatchIn(blob) -> return Finding("This looks like a captcha. Do this step yourself.")
            PAYMENT.containsMatchIn(blob) -> return Finding("This looks like a payment, checkout, or banking screen. Do this step yourself.")
            LOGIN.containsMatchIn(blob) && hasEdit(observation) ->
                return Finding("This looks like a login screen. Do this step yourself.")
            PERMISSION.containsMatchIn(blob) && looksLikeDialog(observation) ->
                return Finding("This looks like a permission dialog. Do this step yourself.")
        }
        for (el in observation.elements) {
            val blocked = BlockedButtons.blockedLabel(el.text).orEmpty().ifBlank {
                BlockedButtons.blockedLabel(el.contentDescription).orEmpty()
            }
            if (blocked.isNotEmpty() && el.clickable) {
                return Finding("The screen has a '$blocked' button. This app will not tap it. Do this step yourself.")
            }
        }
        return null
    }

    fun inspectAction(action: PhoneAction, observation: ScreenObservation): Finding? {
        inspect(observation)?.let { return it }
        when (action) {
            is PhoneAction.Tap -> {
                val el = observation.element(action.elementId)
                    ?: return Finding("That tap does not match a labelled element on this screen.")
                if (ExcludedPackages.isOwnApp(el.packageName) || ExcludedPackages.isOwnApp(observation.packageName)) {
                    return Finding("Refusing to tap this app's own screen.")
                }
                if (ExcludedPackages.isExcluded(el.packageName) || ExcludedPackages.isExcluded(observation.packageName)) {
                    return Finding("Refusing to tap inside an excluded app.")
                }
                if (el.password) return Finding("Refusing to tap a password field.")
                val blocked = BlockedButtons.blockedLabel(el.text)
                    ?: BlockedButtons.blockedLabel(el.contentDescription)
                if (blocked != null) {
                    return Finding("Refusing to tap '$blocked'. Do this step yourself.")
                }
            }
            is PhoneAction.Type -> {
                if (ExcludedPackages.isOwnApp(observation.packageName)) {
                    return Finding("Refusing to type into this app's own screen.")
                }
                if (SecretRedaction.mustOmitText(action.text)) {
                    return Finding("Refusing to type a password or card number. Do this step yourself.")
                }
                if (observation.elements.any { it.password }) {
                    return Finding("Refusing to type while a password field is on screen.")
                }
            }
            is PhoneAction.Scroll -> {
                if (ExcludedPackages.isOwnApp(observation.packageName)) {
                    return Finding("Refusing to scroll this app's own screen.")
                }
            }
            is PhoneAction.OpenApp -> {
                if (ExcludedPackages.isExcluded(action.packageName)) {
                    return Finding("Refusing to open an excluded app.")
                }
            }
            is PhoneAction.Back, is PhoneAction.Home, is PhoneAction.Done, is PhoneAction.HandBack -> Unit
        }
        return null
    }

    /**
     * Password, sign-in code, or payment/financial content. Used to omit screenshots
     * and redact model inputs; other hand-backs (captcha, settings, blocked buttons)
     * are not included.
     */
    fun isSensitiveForModel(observation: ScreenObservation): Boolean {
        if (observation.elements.any { it.password }) return true
        val blob = blob(observation)
        return OTP.containsMatchIn(blob) ||
            PAYMENT.containsMatchIn(blob) ||
            (LOGIN.containsMatchIn(blob) && hasEdit(observation))
    }

    fun looksLikeSecret(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val digits = trimmed.filter { it.isDigit() }
        if (digits.length in 13..19) {
            val leftover = trimmed.filter { !it.isDigit() && !it.isWhitespace() && it != '-' }
            if (leftover.isEmpty()) return true
        }
        return false
    }

    private fun blob(observation: ScreenObservation): String =
        observation.elements.joinToString(" ") { "${it.text} ${it.contentDescription} ${it.resourceId} ${it.className}" }

    private fun hasEdit(observation: ScreenObservation): Boolean =
        observation.elements.any { it.className.contains("EditText", ignoreCase = true) || it.password }

    private fun looksLikeDialog(observation: ScreenObservation): Boolean {
        val labels = observation.elements.map { BlockedButtons.normalize(it.text) }
        return labels.any { it in setOf("allow", "allow once", "deny", "don't allow", "dont allow", "while using the app") }
    }

    private fun looksLikeOwnCard(observation: ScreenObservation): Boolean {
        val blob = blob(observation).lowercase()
        return blob.contains("approve this step") || blob.contains("supervised_approval_card")
    }
}
