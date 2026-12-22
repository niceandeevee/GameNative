package com.winlator.inputcontrols;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.SparseArray;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Tracks which physical controller is Player 1. Only one player is supported: the first connected
 * game controller becomes Player 1, keeps it across reconnects, and is the only pad sent to the game.
 */
public class ControllerManager {
    private static final String TAG = "ControllerManager";

    @SuppressLint("StaticFieldLeak")
    private static ControllerManager instance;


    public static synchronized ControllerManager getInstance() {
        if (instance == null) {
            instance = new ControllerManager();
        }
        return instance;
    }

    private ControllerManager() {
        // Private constructor to prevent direct instantiation.
    }

    // --- Core Properties ---
    private Context context;
    private SharedPreferences preferences;
    private InputManager inputManager;

    // This list will hold all physical game controllers detected by Android.
    private final List<InputDevice> detectedDevices = new ArrayList<>();
    private final SparseArray<String> knownDeviceIdentifiers = new SparseArray<>();

    // Unique identifier of the physical device assigned to Player 1, or null. Volatile: WinHandler's
    // network thread reads it through getPlayer1Identifier().
    private volatile String player1Identifier;
    private final List<OnPlayer1ChangedListener> player1Listeners = new CopyOnWriteArrayList<>();

    private static final long ASSIGN_SETTLE_MS = 300L;
    private final Map<String, Long> firstSeenByIdentifier = new HashMap<>();
    private final Handler settleHandler = new Handler(Looper.getMainLooper());
    private final Runnable settleAssignRunnable = this::autoAssignConnectedDevices;

    public interface OnPlayer1ChangedListener {
        void onPlayer1Changed();
    }

    // Player 1's saved device.
    private static final String PREF_PLAYER1_DEVICE = "controller_slot_0";
    // Saved by older versions for players 2-4 and per-player on/off switches; deleted on startup.
    private static final String[] LEGACY_PREF_KEYS = {
            "controller_slot_1", "controller_slot_2", "controller_slot_3",
            "enabled_slot_0", "enabled_slot_1", "enabled_slot_2", "enabled_slot_3",
    };


    /**
     * Initializes the manager. This must be called once from the main application context.
     * @param context The application context.
     */
    public void init(Context context) {
        this.context = context.getApplicationContext();
        this.preferences = this.context.getSharedPreferences(this.context.getPackageName() + "_preferences", Context.MODE_PRIVATE);
        this.inputManager = (InputManager) this.context.getSystemService(Context.INPUT_SERVICE);

        // On startup, we load saved settings and scan for connected devices.
        player1Identifier = preferences.getString(PREF_PLAYER1_DEVICE, null);
        removeLegacyPrefs();
        autoAssignConnectedDevices();
    }




    /**
     * Scans for all physically connected game controllers and updates the internal list.
     */
    public void scanForDevices() {
        detectedDevices.clear();
        int[] deviceIds = inputManager.getInputDeviceIds();
        Set<String> present = new HashSet<>();
        for (int deviceId : deviceIds) {
            InputDevice device = inputManager.getInputDevice(deviceId);
            // Some handhelds expose built-in controls as virtual devices, so
            // accept any device that reports a real gamepad/joystick shape.
            if (device != null && isGameController(device)) {
                detectedDevices.add(device);
                String ident = getDeviceIdentifier(device);
                knownDeviceIdentifiers.put(deviceId, ident);
                if (ident != null) present.add(ident);
            }
        }
        long now = SystemClock.elapsedRealtime();
        for (String ident : present) {
            if (!firstSeenByIdentifier.containsKey(ident)) {
                firstSeenByIdentifier.put(ident, now);
            }
        }
        firstSeenByIdentifier.keySet().retainAll(present);
    }

    private boolean isSettled(String identifier) {
        Long t = firstSeenByIdentifier.get(identifier);
        return t != null && (SystemClock.elapsedRealtime() - t) >= ASSIGN_SETTLE_MS;
    }

    private void scheduleSettleAssign() {
        settleHandler.removeCallbacks(settleAssignRunnable);
        settleHandler.postDelayed(settleAssignRunnable, ASSIGN_SETTLE_MS + 20L);
    }

    private void removeLegacyPrefs() {
        SharedPreferences.Editor editor = null;
        for (String key : LEGACY_PREF_KEYS) {
            if (!preferences.contains(key)) continue;
            if (editor == null) editor = preferences.edit();
            editor.remove(key);
        }
        if (editor != null) editor.apply();
    }

    /**
     * Saves the Player 1 assignment to SharedPreferences.
     */
    private void saveAssignment() {
        SharedPreferences.Editor editor = preferences.edit();
        if (player1Identifier != null) {
            editor.putString(PREF_PLAYER1_DEVICE, player1Identifier);
        } else {
            editor.remove(PREF_PLAYER1_DEVICE);
        }
        editor.apply();
    }

// --- Helper & Getter Methods ---

    /**
     * Checks if a device is a gamepad or joystick.
     * @param device The InputDevice to check.
     * @return True if the device is a game controller.
     */
    public static boolean isGameController(InputDevice device) {
        if (device == null) return false;

        boolean isGamepad = device.supportsSource(InputDevice.SOURCE_GAMEPAD);
        boolean isJoystick = device.supportsSource(InputDevice.SOURCE_JOYSTICK);

        // Only consider axes reported under a controller source class. Composite HID
        // devices (e.g. keyboards with built-in touchpads) expose AXIS_X/AXIS_Y through
        // SOURCE_MOUSE and may wrongly claim SOURCE_JOYSTICK in their source mask, which
        // caused them to be treated as gamepads. SOURCE_GAMEPAD is queried as well, for
        // drivers that attach the sticks to the gamepad source instead.
        boolean hasAxes =
                ExternalController.hasControllerAxis(device, android.view.MotionEvent.AXIS_X) ||
                        ExternalController.hasControllerAxis(device, android.view.MotionEvent.AXIS_Y);

        boolean[] hasGamepadKeysArray = device.hasKeys(
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_BUTTON_B,
                KeyEvent.KEYCODE_BUTTON_X,
                KeyEvent.KEYCODE_BUTTON_Y
        );

        boolean hasGamepadKeys = false;
        for (boolean hasKey : hasGamepadKeysArray) {
            if (hasKey) {
                hasGamepadKeys = true;
                break;
            }
        }

        return (isGamepad && hasGamepadKeys) ||
                (isJoystick && hasAxes);
    }

    /**
     * Creates a stable, unique identifier string for a given device.
     * This is used for saving and loading assignments.
     * @param device The InputDevice.
     * @return A unique identifier string.
     */
    public static String getDeviceIdentifier(InputDevice device) {
        if (device == null) return null;
        // The descriptor is the most reliable unique ID for a device.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            return device.getDescriptor();
        }
        // Fallback for older Android versions
        return "vendor_" + device.getVendorId() + "_product_" + device.getProductId();
    }

    /**
     * Returns the list of all detected physical game controllers.
     */
    public List<InputDevice> getDetectedDevices() {
        return detectedDevices;
    }

    public void addOnPlayer1ChangedListener(OnPlayer1ChangedListener listener) {
        if (listener != null && !player1Listeners.contains(listener)) {
            player1Listeners.add(listener);
        }
    }

    public void removeOnPlayer1ChangedListener(OnPlayer1ChangedListener listener) {
        player1Listeners.remove(listener);
    }

    private void notifyPlayer1Changed() {
        for (OnPlayer1ChangedListener listener : player1Listeners) {
            listener.onPlayer1Changed();
        }
    }

    private void assignPlayer1(String deviceIdentifier) {
        player1Identifier = deviceIdentifier;
        saveAssignment();
        notifyPlayer1Changed();
    }

    /**
     * Clears any device assignment for Player 1.
     */
    public void unassignPlayer1() {
        assignPlayer1(null);
    }

    /** Identifier of the device assigned to Player 1, or null. Safe to call from any thread. */
    public String getPlayer1Identifier() {
        return player1Identifier;
    }

    /**
     * @param deviceId The ID of the physical device.
     * @return True if the device is assigned to Player 1.
     */
    public boolean isPlayer1Device(int deviceId) {
        String deviceIdentifier = getDeviceIdentifierForDeviceId(deviceId);
        return deviceIdentifier != null && deviceIdentifier.equals(player1Identifier);
    }

    private String getDeviceIdentifierForDeviceId(int deviceId) {
        InputDevice device = inputManager.getInputDevice(deviceId);
        String deviceIdentifier = getDeviceIdentifier(device);
        if (deviceIdentifier != null) {
            knownDeviceIdentifiers.put(deviceId, deviceIdentifier);
            return deviceIdentifier;
        }
        return knownDeviceIdentifiers.get(deviceId);
    }


    /**
     * Gets the InputDevice object that is currently assigned to Player 1.
     * @return The assigned InputDevice, or null if no device is assigned or if the device is not currently connected.
     */
    public InputDevice getPlayer1Device() {
        String assignedIdentifier = player1Identifier;
        if (assignedIdentifier == null) return null;

        // Search our current list of connected devices for one that matches the saved identifier.
        for (InputDevice device : detectedDevices) {
            if (assignedIdentifier.equals(getDeviceIdentifier(device))) {
                return device; // Found it.
            }
        }

        return null; // The assigned device is not currently connected.
    }

    public void onDeviceConnected(int deviceId) {
        InputDevice device = inputManager.getInputDevice(deviceId);
        if (device == null || !isGameController(device)) {
            return;
        }

        String deviceIdentifier = getDeviceIdentifier(device);
        if (deviceIdentifier == null) {
            return;
        }

        knownDeviceIdentifiers.put(deviceId, deviceIdentifier);
        scanForDevices();
        if (deviceIdentifier.equals(player1Identifier)) {
            return;
        }

        if (!isSettled(deviceIdentifier)) {
            scheduleSettleAssign();
            return;
        }

        if (getPlayer1Device() == null) {
            assignPlayer1(deviceIdentifier);
            Log.i(TAG, "Auto-assigned deviceId=" + deviceId + " to Player 1");
            return;
        }
        Log.i(TAG, "Player 1 is taken; deviceId=" + deviceId + " not assigned");
    }

    /**
     * Assigns a connected controller to Player 1 if Player 1 has no connected controller.
     * Built-in controllers can be present before Android dispatches any hot-plug callback,
     * so callers should run this after a device scan during startup/session refresh.
     */
    public void autoAssignConnectedDevices() {
        scanForDevices();
        for (InputDevice device : detectedDevices) {
            String deviceIdentifier = getDeviceIdentifier(device);
            if (deviceIdentifier == null || deviceIdentifier.equals(player1Identifier)) {
                continue;
            }

            if (!isSettled(deviceIdentifier)) {
                scheduleSettleAssign();
                continue;
            }

            if (getPlayer1Device() != null) {
                Log.i(TAG, "Player 1 is taken; connected deviceId=" + device.getId() + " not assigned");
                break;
            }

            knownDeviceIdentifiers.put(device.getId(), deviceIdentifier);
            assignPlayer1(deviceIdentifier);
            Log.i(TAG, "Auto-assigned connected deviceId=" + device.getId() + " to Player 1");
        }
    }

    public void onDeviceDisconnected(int deviceId) {
        String deviceIdentifier = getDeviceIdentifierForDeviceId(deviceId);
        knownDeviceIdentifiers.remove(deviceId);
        scanForDevices();
        if (deviceIdentifier != null && deviceIdentifier.equals(player1Identifier)) {
            assignPlayer1(null);
            Log.i(TAG, "Unassigned disconnected deviceId=" + deviceId + " from Player 1");
        }
    }

    /**
     * Gives Player 1 to this controller when Player 1 has no connected controller, e.g. a pad that
     * reconnected and has not settled yet. A controller pressed while Player 1 is connected is ignored.
     * @return True if the controller was assigned to Player 1.
     */
    public boolean claimPlayer1IfFree(int deviceId) {
        if (isPlayer1Device(deviceId) || getPlayer1Device() != null) return false;
        InputDevice device = inputManager.getInputDevice(deviceId);
        if (!isGameController(device)) return false;
        String deviceIdentifier = getDeviceIdentifier(device);
        if (deviceIdentifier == null) return false;
        knownDeviceIdentifiers.put(deviceId, deviceIdentifier);
        scanForDevices();
        assignPlayer1(deviceIdentifier);
        Log.i(TAG, "deviceId=" + deviceId + " claimed empty Player 1");
        return true;
    }

    /** {@link #claimPlayer1IfFree} for a stick, trigger or d-pad movement past a small threshold. */
    public boolean claimPlayer1OnGamepadMotion(MotionEvent event) {
        return isRealGamepadMotion(event) && claimPlayer1IfFree(event.getDeviceId());
    }

    private static boolean isRealGamepadMotion(MotionEvent event) {
        return Math.abs(event.getAxisValue(MotionEvent.AXIS_X)) > 0.25f
                || Math.abs(event.getAxisValue(MotionEvent.AXIS_Y)) > 0.25f
                || Math.abs(event.getAxisValue(MotionEvent.AXIS_Z)) > 0.25f
                || Math.abs(event.getAxisValue(MotionEvent.AXIS_RZ)) > 0.25f
                || Math.abs(event.getAxisValue(MotionEvent.AXIS_LTRIGGER)) > 0.25f
                || Math.abs(event.getAxisValue(MotionEvent.AXIS_RTRIGGER)) > 0.25f
                || Math.abs(event.getAxisValue(MotionEvent.AXIS_HAT_X)) > 0.25f
                || Math.abs(event.getAxisValue(MotionEvent.AXIS_HAT_Y)) > 0.25f;
    }
}
