// VictoriousOS system contract v1.0. Additive changes only; bump the minor in getContractVersion().
// All structured data is JSON (schemas in contract/schemas). The caller's uid/pid are taken from
// Binder by the service; nothing in these arguments is trusted for identity except clientPackage,
// which must belong to the calling uid and match a pinned signing certificate.
package os.victorious.system;

import os.victorious.system.IVictoriousSystemListener;

interface IVictoriousSystem {
    /** (major << 16) | minor. Clients must refuse a different major. */
    int getContractVersion();

    /** {"contract":{...},"capabilities":{"<wire id>":{"status","tier","detail"}}} */
    String getCapabilityReport(String clientPackage);

    /** Generic authorisation for device/automation capabilities. Returns a broker decision JSON. */
    String authorize(String clientPackage, String capability, String initiator, String nonce, long sentAtMs,
            in String[] target, String fleetDeviceId, String confirmationToken);

    /** vos_resources JSON (schemas/vos_resources.v1.schema.json). */
    String getResources(String clientPackage, String nonce, long sentAtMs);

    /** Admission check before DroidCommand-AI loads a GGUF. model/config JSON per schemas/model_load.v1. */
    String requestModelLoad(String clientPackage, String initiator, String nonce, long sentAtMs,
            String modelJson, String configJson, String priority);
    String reportModelLoaded(String clientPackage, String nonce, long sentAtMs, String modelId,
            long peakBytes, long residentBytes, long loadMs, double tokensPerSecond);
    String reportModelLoadFailed(String clientPackage, String nonce, long sentAtMs, String modelId,
            String outcome, String detail);
    String reportModelUnloaded(String clientPackage, String nonce, long sentAtMs, String modelId);

    /** balanced | ai_priority | dedicated_worker */
    String setMemoryProfile(String clientPackage, String initiator, String nonce, long sentAtMs, String profile,
            boolean persistAcrossReboot, String fleetDeviceId);

    boolean cancelOperation(String operationId);

    void registerListener(String clientPackage, IVictoriousSystemListener listener);
    void unregisterListener(IVictoriousSystemListener listener);
}
