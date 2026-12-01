package com.eveninterface.ipc;

oneway interface IInterfaceSessionCallback {
    void onConnectionStateChanged(String stateJson);
    void onAuthorizationChanged(String authJson);
    void onSessionStateChanged(String sessionId, String stateJson);
    void onInputEvent(String sessionId, String eventJson);
    void onSensorEvent(String sessionId, String sensorJson);
    void onLifecycleEvent(String sessionId, String lifecycleJson);
    void onDeviceStatusChanged(String statusJson);
    void onAudioFrame(String sessionId, in byte[] pcmBytes, int sampleRate, int channels, int seq, long timestampMs);
    void onError(String sessionId, String errorJson);
}
