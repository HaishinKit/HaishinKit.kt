#pragma once
#include <rtc/rtc.hpp>
#include <chrono>
#include <mutex>
#include <array>

// Transport observer only: never consumes, rewrites, or schedules media/feedback.
class RtpStatistics final : public rtc::MediaHandler {
public:
    explicit RtpStatistics(uint32_t localSsrc) : ssrc(localSsrc) {}
    void outgoing(rtc::message_vector &messages, const rtc::message_callback &) override {
        std::lock_guard<std::mutex> lock(mutex);
        count(messages, sentBytes, sentPackets);
    }
    void incoming(rtc::message_vector &messages, const rtc::message_callback &) override {
        std::lock_guard<std::mutex> lock(mutex);
        count(messages, receivedBytes, receivedPackets);
        for (const auto &message : messages) {
            if (message->type != rtc::Message::Control) continue;
            size_t offset = 0;
            while (message->size() - offset >= 4) {
                const auto *p = message->data() + offset;
                const unsigned first = byte(p[0]);
                const size_t length = (1 + (byte(p[2]) << 8) + byte(p[3])) * 4;
                if ((first >> 6) != 2 || length > message->size() - offset) break;
                const unsigned type = byte(p[1]);
                const size_t base = type == 201 ? 8 : 28;
                if ((type == 200 || type == 201) && length >= base + (first & 31) * 24) {
                    for (size_t i = 0; i < (first & 31); ++i) {
                        const auto *block = p + base + i * 24;
                        if (read32(block) != ssrc) continue;
                        fractionLost = byte(block[4]);
                        const auto lost = (byte(block[5]) << 16) | (byte(block[6]) << 8) | byte(block[7]);
                        packetsLost = (lost & 0x800000) ? int64_t(lost) - 0x1000000 : lost;
                        jitter = read32(block + 12);
                        rttMicros = -1;
                        const uint32_t lsr = read32(block + 16);
                        if (lsr != 0) {
                            // RFC 3550 A - LSR - DLSR, in compact NTP units. Modular arithmetic
                            // handles NTP wrap; ignore impossible/stale (>60 s) observations.
                            const auto micros = std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::system_clock::now().time_since_epoch()).count();
                            const uint64_t ntpSeconds = uint64_t(micros / 1000000) + 2208988800ULL;
                            const uint32_t compact = uint32_t((ntpSeconds << 16) | (uint64_t(micros % 1000000) * 65536 / 1000000));
                            const uint32_t delta = compact - lsr - read32(block + 20);
                            if (delta < 60 * 65536U) rttMicros = int64_t(delta) * 1000000 / 65536;
                        }
                        feedbackTime = std::chrono::steady_clock::now();
                        hasFeedback = true;
                    }
                }
                offset += length;
            }
        }
    }
    // bytes sent/received, packets sent/received, fraction lost (/256), signed cumulative
    // packets lost, RTP jitter ticks, RTT microseconds, receiver report age milliseconds.
    std::array<int64_t, 9> snapshot() {
        std::lock_guard<std::mutex> lock(mutex);
        return {sentBytes, receivedBytes, sentPackets, receivedPackets,
            hasFeedback ? fractionLost : -1, hasFeedback ? packetsLost : -1,
            hasFeedback ? jitter : -1, rttMicros,
            hasFeedback ? std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - feedbackTime).count() : -1};
    }
private:
    static unsigned byte(rtc::byte b) { return std::to_integer<unsigned>(b); }
    static uint32_t read32(const rtc::byte *p) { return (byte(p[0]) << 24) | (byte(p[1]) << 16) | (byte(p[2]) << 8) | byte(p[3]); }
    static void count(const rtc::message_vector &messages, int64_t &bytes, int64_t &packets) {
        for (const auto &m : messages) {
            if (m->type == rtc::Message::Control || m->size() < 12 || (byte((*m)[0]) >> 6) != 2) continue;
            bytes += m->size();
            ++packets;
        }
    }
    uint32_t ssrc;
    std::mutex mutex;
    int64_t sentBytes = 0, receivedBytes = 0, sentPackets = 0, receivedPackets = 0;
    int64_t fractionLost = -1, packetsLost = -1, jitter = -1, rttMicros = -1;
    bool hasFeedback = false;
    std::chrono::steady_clock::time_point feedbackTime;
};
