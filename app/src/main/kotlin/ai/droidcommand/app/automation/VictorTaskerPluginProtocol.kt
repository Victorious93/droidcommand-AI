package ai.droidcommand.app.automation

/** Locale/Tasker action plug-in contract; the Bundle contains only an opaque, non-secret workflow ID. */
object VictorTaskerPluginProtocol {
    const val ACTION_EDIT = "com.twofortyfouram.locale.intent.action.EDIT_SETTING"
    const val ACTION_FIRE = "com.twofortyfouram.locale.intent.action.FIRE_SETTING"
    const val EXTRA_BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE"
    const val EXTRA_BLURB = "com.twofortyfouram.locale.intent.extra.BLURB"
    const val WORKFLOW_ID = "ai.droidcommand.victortasker.WORKFLOW_ID"
}
