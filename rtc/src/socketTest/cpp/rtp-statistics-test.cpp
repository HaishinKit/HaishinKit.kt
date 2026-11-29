#include "RtpStatistics.h"
#include <cstdlib>
#include <iostream>

static void require(bool condition, const char *message) {
    if (!condition) { std::cerr << message << std::endl; std::exit(1); }
}
static void put32(rtc::message_ptr &m, size_t offset, uint32_t value) {
    for (int i = 0; i < 4; ++i) (*m)[offset + i] = rtc::byte((value >> (24 - i * 8)) & 255);
}
int main() {
    RtpStatistics stats(42);
    const auto send = [](rtc::message_ptr) {};
    auto initial = stats.snapshot();
    require(initial[0] == 0 && initial[4] == -1 && initial[7] == -1, "Unmeasured feedback must be absent");
    auto rtp = rtc::make_message(100);
    (*rtp)[0] = rtc::byte{0x80};
    rtc::message_vector outgoing{rtp};
    stats.outgoing(outgoing, send);
    stats.incoming(outgoing, send);
    require(outgoing.size() == 1 && outgoing[0] == rtp, "Observer must preserve packets");
    require(stats.snapshot()[0] == 100 && stats.snapshot()[2] == 1, "RTP bytes and packets must be counted");
    require(stats.snapshot()[1] == 100 && stats.snapshot()[3] == 1, "Incoming RTP must be counted");
    auto rr = rtc::make_message(32, rtc::Message::Control);
    (*rr)[0] = rtc::byte{0x81}; (*rr)[1] = rtc::byte{201}; (*rr)[3] = rtc::byte{7};
    put32(rr, 8, 99);
    rtc::message_vector feedback{rr};
    stats.incoming(feedback, send);
    require(stats.snapshot()[4] == -1, "Other SSRC feedback must be ignored");
    put32(rr, 8, 42);
    put32(rr, 12, 0x40fffffe); // Fraction 64/256 and cumulative loss -2.
    put32(rr, 20, 900); // 10 ms at the 90-kHz video clock.
    stats.incoming(feedback, send);
    auto sample = stats.snapshot();
    require(sample[4] == 64 && sample[5] == -2 && sample[6] == 900, "RTCP feedback decoding failed");
    require(sample[7] == -1 && sample[8] >= 0, "Absent LSR must not produce RTT");
    require(sample[1] == 100, "RTCP bytes must not be counted as RTP");
    const auto micros = std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::system_clock::now().time_since_epoch()).count();
    const uint64_t seconds = uint64_t(micros / 1000000) + 2208988800ULL;
    const uint32_t compact = uint32_t((seconds << 16) | (uint64_t(micros % 1000000) * 65536 / 1000000));
    put32(rr, 24, compact - 6554); // About 100 ms since sender report.
    put32(rr, 28, 3277); // About 50 ms receiver processing delay.
    stats.incoming(feedback, send);
    require(stats.snapshot()[7] >= 49000 && stats.snapshot()[7] < 100000, "RTT must exclude receiver delay");
    rr->resize(12);
    stats.incoming(feedback, send);
    require(stats.snapshot()[4] == 64, "Truncated reports must be ignored");
    std::cout << "RTP statistics tests passed\n";
}
