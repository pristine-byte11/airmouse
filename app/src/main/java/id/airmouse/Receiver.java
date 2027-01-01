package id.airmouse;
import android.accessibilityservice.*; import android.graphics.*; import android.os.*; import android.util.DisplayMetrics;
import android.view.*; import android.view.accessibility.*; import android.widget.TextView;
import android.net.wifi.WifiManager;
import java.io.*; import java.net.*;

public class Receiver extends AccessibilityService {
  static final String PIN = String.valueOf(1000 + new java.security.SecureRandom().nextInt(9000));
  final Handler ui = new Handler(Looper.getMainLooper());
  ServerSocket server; WindowManager wm; TextView cursor; WindowManager.LayoutParams lp;

  protected void onServiceConnected() {
    wm = (WindowManager) getSystemService(WINDOW_SERVICE);
    cursor = new TextView(this); cursor.setText("➤"); cursor.setRotation(-135);
    cursor.setTextSize(24); cursor.setTextColor(Color.RED);
    lp = new WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
    lp.gravity = Gravity.TOP | Gravity.START; lp.x = 300; lp.y = 500;
    wm.addView(cursor, lp);
    lock = ((WifiManager) getSystemService(WIFI_SERVICE)).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "airmouse-rx");
    lock.acquire();
    new Thread(this::serve).start();
  }

  void serve() {
    try {
      server = new ServerSocket(5050);
      int wrong = 0;
      while (wrong < 5) {
        try (Socket s = server.accept()) {
          s.setTcpNoDelay(true);
          BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream()));
          if (!PIN.equals(in.readLine())) { wrong++; continue; }
          new PrintWriter(s.getOutputStream(), true).println("OK");
          String line;
          while ((line = in.readLine()) != null) { String l = line;
            if (l.startsWith("M ")) {
              String[] p = l.split(" ");
              synchronized (this) {
                dx += Integer.parseInt(p[1]); dy += Integer.parseInt(p[2]);
                if (!pending) { pending = true; ui.post(this::moveCursor); }
              }
            } else ui.post(() -> handle(l)); }
        } catch (IOException e) { if (server.isClosed()) return; }
      }
      server.close();
    } catch (IOException ignored) {}
  }

  int dx, dy; boolean pending; WifiManager.WifiLock lock;

  void moveCursor() {
    DisplayMetrics m = new DisplayMetrics(); wm.getDefaultDisplay().getRealMetrics(m);
    synchronized (this) {
      lp.x = Math.max(0, Math.min(m.widthPixels - 1, lp.x + dx * 2));
      lp.y = Math.max(0, Math.min(m.heightPixels - 1, lp.y + dy * 2));
      dx = dy = 0; pending = false;
    }
    wm.updateViewLayout(cursor, lp);
  }

  void handle(String line) {
    String[] p = line.split(" ");
    int a = Integer.parseInt(p[1]);
    if (p[0].equals("C")) { if (a == 2) performGlobalAction(GLOBAL_ACTION_BACK); else swipe(0, 30); }
    else if (p[0].equals("S")) swipe(a * 400, 150);
    else key(a, Integer.parseInt(p[2]), (char) Integer.parseInt(p[3]));
  }

  void swipe(int dy, int ms) {
    Path path = new Path(); path.moveTo(lp.x, lp.y);
    if (dy != 0) path.lineTo(lp.x, Math.max(0, lp.y + dy));
    dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(path, 0, ms)).build(), null, null);
  }

  void key(int usage, int mods, char c) {
    if (usage == 0x29) { performGlobalAction(GLOBAL_ACTION_BACK); return; }
    if (usage == 0 && (mods & 8) != 0) { performGlobalAction(GLOBAL_ACTION_HOME); return; }
    if (usage == 0x2B && (mods & 4) != 0) { performGlobalAction(GLOBAL_ACTION_RECENTS); return; }
    AccessibilityNodeInfo n = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
    if (n == null) return;
    if ((mods & 1) != 0) {
      if (c == 'c') n.performAction(AccessibilityNodeInfo.ACTION_COPY);
      if (c == 'x') n.performAction(AccessibilityNodeInfo.ACTION_CUT);
      if (c == 'v') n.performAction(AccessibilityNodeInfo.ACTION_PASTE);
      if (c == 'a' && n.getText() != null) select(n, 0, n.getText().length());
      return;
    }
    if (c == '\n' && Build.VERSION.SDK_INT >= 30) { n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId()); return; }
    StringBuilder t = new StringBuilder(n.getText() == null || n.isShowingHintText() ? "" : n.getText());
    int from = Math.min(n.getTextSelectionStart(), n.getTextSelectionEnd()), to = Math.max(n.getTextSelectionStart(), n.getTextSelectionEnd());
    if (from < 0 || to > t.length()) from = to = t.length();
    if (usage == 0x50 || usage == 0x4F) { int at = Math.max(0, Math.min(t.length(), from + (usage == 0x50 ? -1 : 1))); select(n, at, at); return; }
    if (c == '\b') { if (from == to && from > 0) from--; t.delete(from, to); }
    else if (usage == 0x4C) { if (from == to && to < t.length()) to++; t.delete(from, to); }
    else if (c != 0) { t.replace(from, to, String.valueOf(c)); from++; }
    else return;
    Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t);
    n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
    select(n, from, from);
  }

  void select(AccessibilityNodeInfo n, int from, int to) {
    Bundle b = new Bundle();
    b.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, from);
    b.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, to);
    n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, b);
  }

  public void onAccessibilityEvent(AccessibilityEvent e) {}
  public void onInterrupt() {}
  public void onDestroy() {
    try { if (server != null) server.close(); } catch (IOException ignored) {}
    if (cursor != null) wm.removeView(cursor);
    if (lock != null && lock.isHeld()) lock.release();
  }
}
