package com.eveninterface.ipc;

import com.eveninterface.ipc.IInterfaceSessionCallback;

interface IInterfaceConnectService {
    String getServiceInfo();
    String getConnectionState();
    String getCapabilities();

    String registerApp(String metadataJson, IInterfaceSessionCallback callback);
    String requestPermissions(String packageName, in String[] permissions);
    String getAuthorizationState(String packageName);

    String openSession(String packageName, IInterfaceSessionCallback callback);
    String closeSession(String sessionId);

    String renderPage(String sessionId, String pageLayoutJson);
    String updateText(String sessionId, String textUpgradeJson);
    String renderImage(String sessionId, int containerId, String containerName, int encodingCode, in byte[] imageBytes);

    String startMicrophone(String sessionId);
    String stopMicrophone(String sessionId);
    String setImuEnabled(String sessionId, boolean enabled, int paceMs);
    String getDeviceInfo(String sessionId);
}
