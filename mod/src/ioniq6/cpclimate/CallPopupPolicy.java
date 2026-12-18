package ioniq6.cpclimate;

/** Ownership checks for the EV6 Bluetooth app's automatic incoming-call screen. */
final class CallPopupPolicy {
    static final String BLUETOOTH_APP = "com.hkmc.bluetooth";
    private static final String INCOMING_ACTION = "android.bluetooth.intent.action.INCOMING_CALL";
    private static final String CALL_SCREEN = "com.android.phone.InCallScreen";
    private static final int ACTIVE = 2, INCOMING = 4, WAITING = 5; // MobisBTCallInfo
    private static final int CONTROLLER = 1; // DiPO resource owner on CVEV USA 260507

    enum Decision { SHOW_KIA, KEEP_CARPLAY, CALL_ENDED }

    private CallPopupPolicy() {}

    static boolean automatic(String action, String targetPackage, boolean numberMarker, boolean cameraOff,
                             String componentPackage, String componentClass) {
        return INCOMING_ACTION.equals(action) && BLUETOOTH_APP.equals(targetPackage) && numberMarker && !cameraOff
                && (componentClass == null || (BLUETOOTH_APP.equals(componentPackage) && CALL_SCREEN.equals(componentClass)));
    }

    static boolean samePhone(String expected, String actual) {
        return expected != null && !expected.isEmpty() && expected.equalsIgnoreCase(actual);
    }

    static boolean carPlayOwnsCall(int owner) {
        return owner == CONTROLLER;
    }

    static boolean canWait(boolean carPlayVisible, boolean connected, String carPlayPhone, String handsFreePhone,
                           int handsFreeCall, boolean bluetoothAudioOff) {
        return carPlayVisible && connected && samePhone(carPlayPhone, handsFreePhone) && bluetoothAudioOff
                && (handsFreeCall == INCOMING || handsFreeCall == WAITING);
    }

    /** One incoming launch, from the ownership check through the end of the call. */
    static final class Session {
        final String phone;
        final Watch watch = new Watch();
        boolean confirmed;

        Session(String phone) { this.phone = phone; }

        boolean allowRepeat(boolean connected, String projected, String hfp, Integer call, boolean audioOff, int owner) {
            if (watch.awaitingEvidence() && (!audioOff || !carPlayOwnsCall(owner))) return false;
            return repeat(connected, projected, hfp, call, audioOff);
        }

        // Kia's notification update can issue INCOMING_CALL again *after* the answer.
        // Keep the original deadline or handover polls. A repeat must never reset either.
        boolean repeat(boolean connected, String projected, String hfp, Integer call, boolean audioOff) {
            if (!connected || !samePhone(phone, projected) || !samePhone(phone, hfp) || call == null)
                return false;
            if (call == ACTIVE) return confirmed || audioOff;
            return !confirmed && audioOff && (call == INCOMING || call == WAITING);
        }
    }

    /** After suppression, require two consecutive losses while the same HFP call is still live. */
    static final class Watch {
        private int losses;
        private int missing;
        boolean awaitingEvidence() { return missing != 0; }
        Decision unavailable() {
            losses = 0;
            return ++missing == 1 ? Decision.KEEP_CARPLAY : Decision.CALL_ENDED;
        }
        Decision update(String original, String hfp, Integer call, boolean connected, String projected,
                        int owner, boolean audioActive) {
            if (call != null && call != ACTIVE && call != INCOMING && call != WAITING) return Decision.CALL_ENDED;
            if (hfp != null && !samePhone(original, hfp)) return Decision.CALL_ENDED;
            if (connected && projected != null && !samePhone(original, projected)) return Decision.CALL_ENDED;
            if (hfp == null || call == null || (connected && projected == null)) return unavailable();
            missing = 0;
            // A missing owner sample alone is insufficient to replace a visible call.
            if (!connected || (audioActive && !carPlayOwnsCall(owner))) {
                if (++losses >= 2) return Decision.SHOW_KIA;
            } else losses = 0;
            return Decision.KEEP_CARPLAY;
        }
    }

    static Decision decide(boolean enabled, boolean carPlayVisible, boolean connected,
                           String originalPhone, String handsFreePhone, String carPlayPhone,
                           Integer handsFreeCall, int carPlayCall, boolean bluetoothAudioOff) {
        if (handsFreeCall != null && (handsFreeCall == 0 || handsFreeCall == -1)) return Decision.CALL_ENDED;
        if (handsFreePhone != null && !samePhone(originalPhone, handsFreePhone)) return Decision.CALL_ENDED;
        if (enabled && carPlayVisible && connected && bluetoothAudioOff && handsFreeCall != null
                && (handsFreeCall == ACTIVE || handsFreeCall == INCOMING || handsFreeCall == WAITING)
                && samePhone(originalPhone, handsFreePhone) && samePhone(originalPhone, carPlayPhone) && carPlayOwnsCall(carPlayCall))
            return Decision.KEEP_CARPLAY;
        return Decision.SHOW_KIA;
    }
}
