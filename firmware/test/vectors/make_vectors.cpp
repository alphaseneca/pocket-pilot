// Regenerates the shared ADPCM test vectors (used by the firmware test and the
// Android app's decoder test). Run from firmware/:
//   c++ -std=c++17 -Isrc test/vectors/make_vectors.cpp -o /tmp/mv && /tmp/mv
#include <cmath>
#include <cstdio>
#include <vector>
#include "adpcm.h"

int main() {
  const int n = 3200;  // 0.2 s at 16 kHz
  std::vector<int16_t> pcm(n);
  for (int i = 0; i < n; i++) {
    double t = i / 16000.0;
    double env = std::min(1.0, i / 400.0);  // fade in, like a real clip
    pcm[i] = (int16_t)std::lround(env * (9000 * std::sin(2 * M_PI * 440 * t) + 3000 * std::sin(2 * M_PI * 1250 * t)));
  }
  std::vector<uint8_t> out(n / 2);
  adpcm::Encoder enc;
  enc.encode(pcm.data(), n, out.data());
  FILE* f = fopen("test/vectors/tone.pcm", "wb");
  fwrite(pcm.data(), 2, n, f);
  fclose(f);
  f = fopen("test/vectors/tone.adpcm", "wb");
  fwrite(out.data(), 1, out.size(), f);
  fclose(f);
  printf("wrote %d samples\n", n);
}
