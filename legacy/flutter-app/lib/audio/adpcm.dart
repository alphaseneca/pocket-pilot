// IMA-ADPCM decoder matching firmware/src/adpcm.h, plus WAV helpers.
import 'dart:io';
import 'dart:math' as math;
import 'dart:typed_data';

const List<int> _stepTable = [
  7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, //
  45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209,
  230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876,
  963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024,
  3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493,
  10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086,
  29794, 32767,
];
const List<int> _indexTable = [-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8];

/// Decodes a whole clip (low nibble first, starting from predictor 0, index 0).
Int16List decodeAdpcm(Uint8List data) {
  final out = Int16List(data.length * 2);
  var predictor = 0;
  var index = 0;
  var o = 0;
  int decode(int code) {
    final step = _stepTable[index];
    var delta = step >> 3;
    if (code & 4 != 0) delta += step;
    if (code & 2 != 0) delta += step >> 1;
    if (code & 1 != 0) delta += step >> 2;
    predictor += (code & 8 != 0) ? -delta : delta;
    if (predictor > 32767) predictor = 32767;
    if (predictor < -32768) predictor = -32768;
    index += _indexTable[code];
    if (index < 0) index = 0;
    if (index > 88) index = 88;
    return predictor;
  }

  for (final b in data) {
    out[o++] = decode(b & 0x0f);
    out[o++] = decode(b >> 4);
  }
  return out;
}

/// Converts to float samples in [-1, 1] and boosts quiet recordings so the
/// loudest part sits at about 90 % (the stick's microphone is quiet).
Float32List normalize(Int16List pcm) {
  var peak = 1;
  for (final s in pcm) {
    final a = s.abs();
    if (a > peak) peak = a;
  }
  final gain = math.min(12.0, 0.9 * 32767 / peak);
  final out = Float32List(pcm.length);
  for (var i = 0; i < pcm.length; i++) {
    out[i] = (pcm[i] * gain / 32768.0).clamp(-1.0, 1.0);
  }
  return out;
}

Future<void> writeWav(String path, Float32List samples, int sampleRate) async {
  final dataLen = samples.length * 2;
  final b = ByteData(44 + dataLen);
  void str(int o, String s) {
    for (var i = 0; i < s.length; i++) {
      b.setUint8(o + i, s.codeUnitAt(i));
    }
  }

  str(0, 'RIFF');
  b.setUint32(4, 36 + dataLen, Endian.little);
  str(8, 'WAVE');
  str(12, 'fmt ');
  b.setUint32(16, 16, Endian.little);
  b.setUint16(20, 1, Endian.little); // PCM
  b.setUint16(22, 1, Endian.little); // mono
  b.setUint32(24, sampleRate, Endian.little);
  b.setUint32(28, sampleRate * 2, Endian.little);
  b.setUint16(32, 2, Endian.little);
  b.setUint16(34, 16, Endian.little);
  str(36, 'data');
  b.setUint32(40, dataLen, Endian.little);
  for (var i = 0; i < samples.length; i++) {
    b.setInt16(44 + i * 2, (samples[i] * 32767).round(), Endian.little);
  }
  await File(path).writeAsBytes(b.buffer.asUint8List(), flush: true);
}

/// Reads a 16-bit mono PCM WAV written by [writeWav].
({Float32List samples, int sampleRate}) readWav(String path) {
  final bytes = File(path).readAsBytesSync();
  final b = ByteData.sublistView(bytes);
  final sampleRate = b.getUint32(24, Endian.little);
  final n = (bytes.length - 44) ~/ 2;
  final out = Float32List(n);
  for (var i = 0; i < n; i++) {
    out[i] = b.getInt16(44 + i * 2, Endian.little) / 32768.0;
  }
  return (samples: out, sampleRate: sampleRate);
}
