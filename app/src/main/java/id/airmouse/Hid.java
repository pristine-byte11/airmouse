package id.airmouse;

class Hid {
  static final byte[] DESCRIPTOR = bytes(
    // mouse, report ID 1
    0x05,1, 0x09,2, 0xA1,1, 0x85,1, 0x09,1, 0xA1,0, 0x05,9, 0x19,1, 0x29,3, 0x15,0, 0x25,1,
    0x95,3, 0x75,1, 0x81,2, 0x95,1, 0x75,5, 0x81,3, 0x05,1, 0x09,0x30, 0x09,0x31, 0x09,0x38,
    0x15,0x81, 0x25,0x7F, 0x75,8, 0x95,3, 0x81,6, 0xC0, 0xC0,
    // keyboard, report ID 2
    0x05,1, 0x09,6, 0xA1,1, 0x85,2, 0x05,7, 0x19,0xE0, 0x29,0xE7, 0x15,0, 0x25,1, 0x75,1, 0x95,8, 0x81,2,
    0x95,1, 0x75,8, 0x81,1, 0x95,6, 0x75,8, 0x15,0, 0x25,0x65, 0x19,0, 0x29,0x65, 0x81,0, 0xC0);

  static byte[] bytes(int... v) {
    byte[] b = new byte[v.length];
    for (int i = 0; i < v.length; i++) b[i] = (byte) v[i];
    return b;
  }

  // layout keyboard US; posisi karakter + 4 = kode HID
  static final String PLAIN = "abcdefghijklmnopqrstuvwxyz1234567890\n\u001b\b\t -=[]\\\u0000;'`,./";
  static final String SHIFT = "ABCDEFGHIJKLMNOPQRSTUVWXYZ!@#$%^&*()\n\u001b\b\t _+{}|\u0000:\"~<>?";

  static int usage(String k) {
    String names = "Caps F1 F2 F3 F4 F5 F6 F7 F8 F9 F10 F11 F12 PrtSc ScrLk Pause Ins Home PgUp Del End PgDn → ← ↓ ↑";
    int i = java.util.Arrays.asList(names.split(" ")).indexOf(k);
    if (i >= 0) return 0x39 + i;
    if (k.equals("Esc")) return 0x29;
    if (k.equals("⌫")) return 0x2A;
    if (k.equals("Tab")) return 0x2B;
    if (k.equals("Enter")) return 0x28;
    if (k.equals("Spasi")) return 0x2C;
    return PLAIN.indexOf(k.charAt(0)) + 4;
  }

  static int character(int usage, boolean shift) {
    int i = usage - 4;
    return i >= 0 && i < PLAIN.length() ? (shift ? SHIFT : PLAIN).charAt(i) : 0;
  }
}
