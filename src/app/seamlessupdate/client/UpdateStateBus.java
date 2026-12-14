package app.seamlessupdate.client;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Lightweight in-process bus that streams live verify/install/validate/finalize/reboot state
 * from {@link Service} to {@link UpdateCheckActivity}.
 */
final class UpdateStateBus {

    enum Stage {
        IDLE,
        VERIFYING,
        INSTALLING,
        VALIDATING,
        FINALIZING,
        READY_TO_REBOOT,
        ERROR
    }

    static final class Snapshot {
        final Stage stage;
        final int percent;
        final String message;

        Snapshot(Stage stage, int percent, String message) {
            this.stage = stage;
            this.percent = Math.max(0, Math.min(100, percent));
            this.message = message;
        }
    }

    interface Listener {
        void onStateChanged(Snapshot snapshot);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArraySet<Listener> LISTENERS = new CopyOnWriteArraySet<>();
    private static volatile Snapshot sCurrent = new Snapshot(Stage.IDLE, 0, null);

    private UpdateStateBus() {}

    static Snapshot getCurrent() {
        return sCurrent;
    }

    static boolean isActiveInstall() {
        final Stage s = sCurrent.stage;
        return s == Stage.VERIFYING
                || s == Stage.INSTALLING
                || s == Stage.VALIDATING
                || s == Stage.FINALIZING;
    }

    static void post(Stage stage, int percent, String message) {
        final Snapshot snap = new Snapshot(stage, percent, message);
        sCurrent = snap;
        MAIN.post(() -> {
            for (Listener l : LISTENERS) {
                l.onStateChanged(snap);
            }
        });
    }

    static void reset() {
        post(Stage.IDLE, 0, null);
    }

    static void addListener(Listener listener) {
        LISTENERS.add(listener);
        final Snapshot snap = sCurrent;
        MAIN.post(() -> listener.onStateChanged(snap));
    }

    static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }
}
