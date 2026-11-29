package os.victorious.system;

// Callbacks are oneway: a slow or dead client can never block the system service.
oneway interface IVictoriousSystemListener {
    // {"action":"unload"|"reduce_context"|"pause_background","model_id":...,"to_tokens":...,"reason":...}
    void onPressureAction(String actionJson);
    void onProfileChanged(String profile);
}
