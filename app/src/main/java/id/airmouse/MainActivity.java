package id.airmouse;
import android.app.*; import android.bluetooth.*; import android.content.*; import android.hardware.*; import android.net.wifi.WifiManager;
import android.os.*; import android.provider.Settings; import android.view.*; import android.widget.*;
import java.io.*; import java.net.*; import java.util.*; import java.util.concurrent.*;

public class MainActivity extends Activity implements SensorEventListener {
  TextView status; SensorManager sm; WifiManager.WifiLock lock;
  BluetoothAdapter bt; BluetoothHidDevice hid; BluetoothDevice host;
  volatile PrintWriter wifi; Socket socket; final ExecutorService io = Executors.newSingleThreadExecutor();
  int netX, netY; boolean netPending, moving, caps; float restX, restY;
  int mods, buttons;
  final Map<Integer, TextView> modKeys = new HashMap<>();

  public void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    sm = (SensorManager) getSystemService(SENSOR_SERVICE);
    bt = BluetoothAdapter.getDefaultAdapter();
    lock = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE))
        .createWifiLock(Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY : WifiManager.WIFI_MODE_FULL_HIGH_PERF, "airmouse");
    if (Build.VERSION.SDK_INT >= 31) requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH_ADVERTISE"}, 1);

    LinearLayout root = new LinearLayout(this); root.setOrientation(1); setContentView(root);
    LinearLayout top = row(root, 1);
    status = key(top, "Belum tersambung", 3); 
    tap(key(top, "Bluetooth", 1), this::btMenu);
    tap(key(top, "Wi-Fi", 1), this::askWifi);
    tap(key(top, "Jadi penerima", 1), () -> new AlertDialog.Builder(this)
        .setMessage("IP: " + ip() + "\nPIN: " + Receiver.PIN + "\nAktifkan AirMouse di Aksesibilitas.")
        .setPositiveButton("Pengaturan", (d, w) -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))).show());

    String[] rows = {"Esc F1 F2 F3 F4 F5 F6 F7 F8 F9 F10 F11 F12 Del", "PrtSc Ins Home End PgUp PgDn",
        "` 1 2 3 4 5 6 7 8 9 0 - = ⌫", "Tab q w e r t y u i o p [ ] \\", "Caps a s d f g h j k l ; ' Enter",
        "Shift z x c v b n m , . / ↑ Shift", "Ctrl Fn Win Alt Spasi Alt Ctrl ← ↓ →"};
    for (String r : rows) {
      LinearLayout line = row(root, 1);
      for (String k : r.split(" ")) {
        float w = k.equals("Spasi") ? 5 : k.equals("Enter") || k.equals("⌫") ? 2 : k.equals("Shift") || k.equals("Caps") || k.equals("Tab") ? 1.6f : 1;
        bind(key(line, k, w), k);
      }
    }

    LinearLayout bottom = row(root, 4);
    mouseButton(key(bottom, "Klik kiri", 1), 1);
    trackpad(key(bottom, "TRACKPAD\nketuk = klik, dua jari = scroll", 4));
    mouseButton(key(bottom, "Klik kanan", 1), 2);
    key(bottom, "TAHAN\nGerak HP", 1).setOnTouchListener((v, e) -> {
      moving = e.getActionMasked() != MotionEvent.ACTION_UP && e.getActionMasked() != MotionEvent.ACTION_CANCEL; return true; });
  }

  LinearLayout row(LinearLayout root, float weight) {
    LinearLayout l = new LinearLayout(this); root.addView(l, new LinearLayout.LayoutParams(-1, 0, weight)); return l;
  }
  TextView key(LinearLayout line, String text, float weight) {
    TextView t = new TextView(this); t.setText(text); t.setGravity(Gravity.CENTER); t.setBackgroundColor(0xFF2B2D35); t.setTextColor(-1);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, weight); p.setMargins(2, 2, 2, 2); line.addView(t, p); return t;
  }
  void tap(TextView t, Runnable r) { t.setOnClickListener(v -> r.run()); }
  void say(String s) { runOnUiThread(() -> status.setText(s)); }

  // ---------- Keyboard: kirim saat tombol ditekan, bukan saat dilepas ----------
  void bind(TextView t, String k) {
    int mod = k.equals("Ctrl") ? 1 : k.equals("Shift") ? 2 : k.equals("Alt") ? 4 : k.equals("Win") ? 8 : k.equals("Fn") ? 256 : 0;
    if (mod != 0) modKeys.put(t.hashCode(), t);
    t.setTag(mod);
    t.setOnTouchListener((v, e) -> {
      int a = e.getActionMasked();
      if (a == MotionEvent.ACTION_DOWN) {
        v.setAlpha(0.5f);
        if (mod != 0) {
          if ((mods & mod) != 0) { send(0, mods & 255, 0); release(); mods = 0; } else mods |= mod;
        } else {
          int u = Hid.usage(k), m = mods & 255;
          if ((mods & 256) != 0) u = u == 0x52 ? 0x4B : u == 0x51 ? 0x4E : u == 0x50 ? 0x4A : u == 0x4F ? 0x4D : u;
          boolean upper = (m & 2) != 0;
          if (caps && k.length() == 1 && Character.isLetter(k.charAt(0))) upper = !upper;
          if (k.equals("Caps")) caps = !caps;
          send(u, m, Hid.character(u, upper));
        }
        shade();
      } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
        v.setAlpha(1);
        if (mod == 0) { release(); mods = 0; shade(); }
      }
      return true;
    });
  }
  void shade() {
    for (TextView t : modKeys.values()) t.setBackgroundColor((mods & (Integer) t.getTag()) != 0 ? 0xFF3B5BDB : 0xFF2B2D35);
  }
  void send(int usage, int m, int ch) {
    if (host != null) hid.sendReport(host, 2, Hid.bytes(m, 0, usage, 0, 0, 0, 0, 0));
    net("K " + usage + " " + m + " " + ch);
  }
  void release() { if (host != null) hid.sendReport(host, 2, new byte[8]); }

  // ---------- Mouse ----------
  void trackpad(TextView pad) {
    pad.setOnTouchListener(new View.OnTouchListener() {
      float x, y, travel, scrolled; boolean two;
      public boolean onTouch(View v, MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) { travel = scrolled = 0; two = false; }
        else if (a == MotionEvent.ACTION_POINTER_DOWN) two = true;
        else if (a == MotionEvent.ACTION_MOVE) {
          float dx = e.getX(0) - x, dy = e.getY(0) - y; travel += Math.abs(dx) + Math.abs(dy);
          if (two) { scrolled += dy; if (Math.abs(scrolled) > 40) { scroll(scrolled > 0 ? 1 : -1); scrolled = 0; } }
          else move(dx * 1.4f, dy * 1.4f);
        } else if (a == MotionEvent.ACTION_UP && !two && travel < 15 && e.getEventTime() - e.getDownTime() < 250) click(1);
        x = e.getX(0); y = e.getY(0);
        if (a == MotionEvent.ACTION_POINTER_UP) { int other = e.getActionIndex() == 0 ? 1 : 0; x = e.getX(other); y = e.getY(other); }
        return true;
      }
    });
  }
  void mouseButton(TextView t, int b) {
    t.setOnTouchListener((v, e) -> {
      int a = e.getActionMasked();
      if (a == MotionEvent.ACTION_DOWN) { buttons |= b; mouse(0, 0, 0); net("C " + b); }
      else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { buttons &= ~b; mouse(0, 0, 0); }
      return true;
    });
  }
  void mouse(int x, int y, int wheel) {
    if (host != null) hid.sendReport(host, 1, Hid.bytes(buttons, x, y, wheel));
  }
  void click(int b) { buttons |= b; mouse(0, 0, 0); buttons &= ~b; mouse(0, 0, 0); net("C " + b); }
  void scroll(int d) { mouse(0, 0, d); net("S " + d); }
  void move(float dx, float dy) {
    restX += dx; restY += dy;
    int x = Math.max(-127, Math.min(127, (int) restX)), y = Math.max(-127, Math.min(127, (int) restY));
    restX -= x; restY -= y;
    if (x == 0 && y == 0) return;
    mouse(x, y, 0);
    if (wifi == null) return;
    synchronized (this) {   // gabungkan gerakan yang belum terkirim agar tidak antre
      netX += x; netY += y;
      if (netPending) return;
      netPending = true;
    }
    io.execute(() -> {
      String line;
      synchronized (this) { line = "M " + netX + " " + netY; netX = netY = 0; netPending = false; }
      write(line);
    });
  }
  public void onSensorChanged(SensorEvent e) {
    if (!moving) return;
    float gx = e.values[2], gy = e.values[0];   // landscape: putar = horizontal, angguk = vertikal
    float flip = getWindowManager().getDefaultDisplay().getRotation() == Surface.ROTATION_270 ? -1 : 1;
    move(Math.abs(gx) < 0.02f ? 0 : -gx * 10, Math.abs(e.values[1]) < 0.02f ? 0 : e.values[1] * 10 * flip);
  }
  public void onAccuracyChanged(Sensor s, int a) {}
  protected void onResume() {
    super.onResume(); lock.acquire();
    Sensor g = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
    if (g != null) sm.registerListener(this, g, 8000, 0);   // sekitar 125 Hz, tanpa batching
  }
  protected void onPause() { super.onPause(); moving = false; sm.unregisterListener(this); lock.release(); }

  // ---------- Bluetooth ----------
  void btMenu() {
    new AlertDialog.Builder(this).setItems(new String[]{"1. Aktifkan HID", "2. Buat terlihat", "3. Pilih HP target"}, (d, i) -> {
      if (i == 0) startHid();
      else if (i == 1) startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE));
      else pick();
    }).show();
  }
  void startHid() {
    if (bt == null || !bt.isEnabled()) { say("Nyalakan Bluetooth"); return; }
    if (hid != null) return;
    bt.getProfileProxy(this, new BluetoothProfile.ServiceListener() {
      public void onServiceConnected(int p, BluetoothProfile proxy) {
        hid = (BluetoothHidDevice) proxy;
        BluetoothHidDeviceAppQosSettings qos = new BluetoothHidDeviceAppQosSettings(
            BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT, 800, 9, 0, 11250, BluetoothHidDeviceAppQosSettings.MAX);
        hid.registerApp(new BluetoothHidDeviceAppSdpSettings("AirMouse", "Mouse+Keyboard", "id",
            BluetoothHidDevice.SUBCLASS1_COMBO, Hid.DESCRIPTOR), null, qos, getMainExecutor(), new BluetoothHidDevice.Callback() {
          public void onAppStatusChanged(BluetoothDevice d, boolean ok) { say(ok ? "HID siap" : "HID gagal"); }
          public void onConnectionStateChanged(BluetoothDevice d, int s) {
            if (s == BluetoothProfile.STATE_CONNECTED) { host = d; closeWifi(); say("BT: " + d.getName()); }
            else if (s == BluetoothProfile.STATE_DISCONNECTED) { host = null; say("BT terputus"); }
          }
        });
      }
      public void onServiceDisconnected(int p) { hid = null; host = null; }
    }, BluetoothProfile.HID_DEVICE);
  }
  void pick() {
    if (hid == null) { say("Aktifkan HID dulu"); return; }
    List<BluetoothDevice> list = new ArrayList<>(bt.getBondedDevices());
    String[] names = new String[list.size()];
    for (int i = 0; i < names.length; i++) names[i] = list.get(i).getName();
    new AlertDialog.Builder(this).setItems(names, (d, i) -> hid.connect(list.get(i))).show();
  }

  // ---------- Wi-Fi ----------
  void askWifi() {
    EditText e = new EditText(this); e.setHint("IP PIN, contoh: 192.168.1.5 1234");
    new AlertDialog.Builder(this).setView(e).setPositiveButton("Sambung", (d, w) -> {
      String[] p = e.getText().toString().trim().split("\\s+");
      if (p.length != 2) { say("Isi IP lalu PIN"); return; }
      io.execute(() -> {
        try {
          closeWifi(); socket = new Socket(); socket.setTcpNoDelay(true); socket.connect(new InetSocketAddress(p[0], 5050), 4000);
          PrintWriter out = new PrintWriter(socket.getOutputStream(), true); out.println(p[1]);
          if (!"OK".equals(new BufferedReader(new InputStreamReader(socket.getInputStream())).readLine())) throw new IOException("PIN salah");
          wifi = out; say("Wi-Fi tersambung");
        } catch (IOException x) { say("Gagal: " + x.getMessage()); }
      });
    }).show();
  }
  void closeWifi() { wifi = null; try { if (socket != null) socket.close(); } catch (IOException ignored) {} }
  void write(String line) {
    PrintWriter out = wifi;
    if (out != null) { out.println(line); if (out.checkError()) { wifi = null; say("Wi-Fi terputus"); } }
  }
  void net(String line) { if (wifi != null) io.execute(() -> write(line)); }
  String ip() {
    try {
      for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces()))
        for (InetAddress a : Collections.list(n.getInetAddresses()))
          if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
    } catch (SocketException ignored) {}
    return "(tidak ada Wi-Fi)";
  }
}
