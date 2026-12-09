// Host-side unit tests for the stick's IMA-ADPCM encoder (pio test -e native).
#include <unity.h>
#include <cmath>
#include <cstdio>
#include <vector>
#include "../../src/adpcm.h"

static std::vector<uint8_t> readFile(const char* path) {
  std::vector<uint8_t> data;
  FILE* f = fopen(path, "rb");
  if (!f) return data;
  int c;
  while ((c = fgetc(f)) != EOF) data.push_back((uint8_t)c);
  fclose(f);
  return data;
}

// Reference IMA-ADPCM decoder (same algorithm as the app's Audio.decodeAdpcm).
static std::vector<int16_t> decode(const std::vector<uint8_t>& in) {
  std::vector<int16_t> out;
  int32_t pred = 0, index = 0;
  auto one = [&](uint8_t code) {
    int32_t step = adpcm::kStepTable[index];
    int32_t delta = step >> 3;
    if (code & 4) delta += step;
    if (code & 2) delta += step >> 1;
    if (code & 1) delta += step >> 2;
    pred += (code & 8) ? -delta : delta;
    if (pred > 32767) pred = 32767;
    if (pred < -32768) pred = -32768;
    index += adpcm::kIndexTable[code];
    if (index < 0) index = 0;
    if (index > 88) index = 88;
    out.push_back((int16_t)pred);
  };
  for (uint8_t b : in) { one(b & 0x0F); one(b >> 4); }
  return out;
}

void setUp() {}
void tearDown() {}

void test_matches_shared_vector() {
  auto pcmBytes = readFile("test/vectors/tone.pcm");
  auto expected = readFile("test/vectors/tone.adpcm");
  TEST_ASSERT_TRUE_MESSAGE(!pcmBytes.empty() && !expected.empty(), "run from firmware/ so test/vectors is found");
  size_t n = pcmBytes.size() / 2;
  std::vector<int16_t> pcm(n);
  for (size_t i = 0; i < n; i++) pcm[i] = (int16_t)(pcmBytes[2 * i] | (pcmBytes[2 * i + 1] << 8));
  std::vector<uint8_t> out(n / 2);
  adpcm::Encoder enc;
  TEST_ASSERT_EQUAL(n / 2, enc.encode(pcm.data(), n, out.data()));
  TEST_ASSERT_EQUAL_UINT8_ARRAY(expected.data(), out.data(), expected.size());
}

void test_round_trip_quality() {
  const size_t n = 4000;
  std::vector<int16_t> pcm(n);
  for (size_t i = 0; i < n; i++) pcm[i] = (int16_t)(8000 * std::sin(2 * M_PI * 300 * i / 16000.0));
  std::vector<uint8_t> enc(n / 2);
  adpcm::Encoder e;
  e.encode(pcm.data(), n, enc.data());
  auto dec = decode(enc);
  double sig = 0, err = 0;
  for (size_t i = 400; i < n; i++) {  // skip the adaptation at the start
    sig += (double)pcm[i] * pcm[i];
    err += (double)(pcm[i] - dec[i]) * (pcm[i] - dec[i]);
  }
  double snr = 10 * std::log10(sig / err);
  TEST_ASSERT_GREATER_THAN_MESSAGE(20, (int)snr, "ADPCM round trip should keep > 20 dB SNR");
}

void test_silence_stays_quiet_and_reset_works() {
  std::vector<int16_t> zeros(200, 0);
  std::vector<uint8_t> out(100);
  adpcm::Encoder e;
  e.predictor = 1234;
  e.index = 40;
  e.reset();
  e.encode(zeros.data(), zeros.size(), out.data());
  for (int16_t s : decode(out)) TEST_ASSERT_INT_WITHIN(16, 0, s);
}

void test_clamps_full_scale() {
  std::vector<int16_t> loud(400);
  for (size_t i = 0; i < loud.size(); i++) loud[i] = (i / 50) % 2 ? 32767 : -32768;
  std::vector<uint8_t> out(200);
  adpcm::Encoder e;
  e.encode(loud.data(), loud.size(), out.data());
  TEST_ASSERT_TRUE(e.predictor <= 32767 && e.predictor >= -32768);
  TEST_ASSERT_TRUE(e.index >= 0 && e.index <= 88);
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(test_matches_shared_vector);
  RUN_TEST(test_round_trip_quality);
  RUN_TEST(test_silence_stays_quiet_and_reset_works);
  RUN_TEST(test_clamps_full_scale);
  return UNITY_END();
}
