// Bluetooth protocol shared with the stick firmware (firmware/src/main.cpp).
import 'dart:typed_data';

const String kServiceUuid = 'b5a10000-6a1b-4c8e-9d2f-1d5c0e7a1d00';
const String kTxUuid = 'b5a10001-6a1b-4c8e-9d2f-1d5c0e7a1d00'; // stick -> phone
const String kRxUuid = 'b5a10002-6a1b-4c8e-9d2f-1d5c0e7a1d00'; // phone -> stick

// Packets from the stick.
const int pktStart = 0x01; // u32 clipId, u32 totalBytes, u32 sampleRate, u32 recordedAtUnix
const int pktData = 0x02; // u32 offset, bytes...
const int pktEnd = 0x03; // u32 clipId
const int pktInfo = 0x04; // u8 battery%, u8 charging, u16 pending

// Commands to the stick.
const int cmdAck = 0x41; // 'A' u32 clipId, u32 nextOffset
const int cmdDone = 0x44; // 'D' u32 clipId
const int cmdTime = 0x54; // 'T' u32 unix
const int cmdStatus = 0x53; // 'S' text

int readU32(List<int> b, int o) =>
    b[o] | (b[o + 1] << 8) | (b[o + 2] << 16) | (b[o + 3] << 24);

Uint8List cmdWithU32s(int cmd, List<int> values) {
  final out = Uint8List(1 + 4 * values.length);
  out[0] = cmd;
  final bd = ByteData.sublistView(out);
  for (var i = 0; i < values.length; i++) {
    bd.setUint32(1 + 4 * i, values[i], Endian.little);
  }
  return out;
}
