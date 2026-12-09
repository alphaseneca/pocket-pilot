// IMA ADPCM (4 bits per sample) encoder.
// The phone app has a matching decoder (rn-app/.../core/Audio.kt); both are
// tested against the same vectors in firmware/test/vectors.
// A clip always starts with predictor = 0 and index = 0, and the two
// 4-bit codes of a byte are stored low nibble first.
#pragma once
#include <stdint.h>
#include <stddef.h>

namespace adpcm {

static const int16_t kStepTable[89] = {
    7,     8,     9,     10,    11,    12,    13,    14,    16,    17,    19,
    21,    23,    25,    28,    31,    34,    37,    41,    45,    50,    55,
    60,    66,    73,    80,    88,    97,    107,   118,   130,   143,   157,
    173,   190,   209,   230,   253,   279,   307,   337,   371,   408,   449,
    494,   544,   598,   658,   724,   796,   876,   963,   1060,  1166,  1282,
    1411,  1552,  1707,  1878,  2066,  2272,  2499,  2749,  3024,  3327,  3660,
    4026,  4428,  4871,  5358,  5894,  6484,  7132,  7845,  8630,  9493,  10442,
    11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794,
    32767};

static const int8_t kIndexTable[16] = {-1, -1, -1, -1, 2, 4, 6, 8,
                                       -1, -1, -1, -1, 2, 4, 6, 8};

struct Encoder {
  int32_t predictor = 0;
  int32_t index = 0;

  void reset() { predictor = 0; index = 0; }

  uint8_t encodeSample(int16_t sample) {
    int32_t step = kStepTable[index];
    int32_t diff = (int32_t)sample - predictor;
    uint8_t code = 0;
    if (diff < 0) { code = 8; diff = -diff; }
    int32_t delta = step >> 3;
    if (diff >= step) { code |= 4; diff -= step; delta += step; }
    step >>= 1;
    if (diff >= step) { code |= 2; diff -= step; delta += step; }
    step >>= 1;
    if (diff >= step) { code |= 1; delta += step; }
    predictor += (code & 8) ? -delta : delta;
    if (predictor > 32767) predictor = 32767;
    if (predictor < -32768) predictor = -32768;
    index += kIndexTable[code];
    if (index < 0) index = 0;
    if (index > 88) index = 88;
    return code;
  }

  // Encodes `count` samples (must be even) into count/2 bytes at `out`.
  size_t encode(const int16_t* in, size_t count, uint8_t* out) {
    size_t n = 0;
    for (size_t i = 0; i + 1 < count; i += 2) {
      uint8_t lo = encodeSample(in[i]);
      uint8_t hi = encodeSample(in[i + 1]);
      out[n++] = (uint8_t)(lo | (hi << 4));
    }
    return n;
  }
};

}  // namespace adpcm
