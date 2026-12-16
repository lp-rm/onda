// One process per tune. All inputs, including the stream address, arrive on a private pipe.
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <vlc/vlc.h>
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <iostream>
#include <mutex>
#include <string>
#include <thread>

namespace {
std::mutex output;
std::atomic<bool> running{true};
std::atomic<unsigned> frames{0};
std::atomic<int> survey{0};
std::mutex readingsLock;
std::string readings;

// Each packet starts with eight little-endian uint32s. Zero width means JSON.
struct Header {
    unsigned length, width, height, pitch, lines, uvPitch, uvLines, reserved;
};
static_assert(sizeof(Header) == 32);

void writeBytes(const void* data, unsigned size) {
    DWORD written = 0;
    if (!WriteFile(GetStdHandle(STD_OUTPUT_HANDLE), data, size, &written, nullptr) || written != size)
        ExitProcess(0); // The parent closed its end of the pipe.
}

void report(const std::string& json) {
    Header header{static_cast<unsigned>(json.size())};
    std::lock_guard<std::mutex> guard(output);
    writeBytes(&header, sizeof(header));
    writeBytes(json.data(), header.length);
}

unsigned aligned(unsigned n) { return (n + 31) & ~31u; }

unsigned setup(void** opaque, char* chroma, unsigned* width, unsigned* height,
               unsigned* pitch, unsigned* lines) {
    if (!*width || !*height || *width > 8192 || *height > 8192) return 0;
    memcpy(chroma, "I420", 4);
    pitch[0] = aligned(*width);
    lines[0] = aligned(*height);
    pitch[1] = pitch[2] = aligned((*width + 1) / 2);
    lines[1] = lines[2] = aligned((*height + 1) / 2);
    unsigned size = pitch[0] * lines[0] + 2 * pitch[1] * lines[1];
    auto packet = static_cast<Header*>(_aligned_malloc(sizeof(Header) + size, 32));
    if (!packet) return 0;
    *packet = {size, *width, *height, pitch[0], lines[0], pitch[1], lines[1]};
    *opaque = packet;
    return 1;
}

void* lockFrame(void* opaque, void** planes) {
    auto packet = static_cast<Header*>(opaque);
    auto y = reinterpret_cast<uint8_t*>(packet + 1);
    auto u = y + packet->pitch * packet->lines;
    planes[0] = y;
    planes[1] = u;
    planes[2] = u + packet->uvPitch * packet->uvLines;
    return packet;
}

void display(void*, void* picture) {
    auto packet = static_cast<Header*>(picture);
    std::lock_guard<std::mutex> guard(output);
    writeBytes(packet, sizeof(Header) + packet->length);
    ++frames;
}

std::string quote(const char* name) {
    std::string result = "\"";
    for (const char* p = name; p && *p; ++p) {
        if (*p == '"' || *p == '\\') result += '\\';
        if (static_cast<unsigned char>(*p) >= 32) result += *p;
    }
    return result + "\"";
}

std::string tracks(libvlc_track_description_t* head) {
    std::string json = "[";
    for (auto item = head; item; item = item->p_next) {
        if (item->i_id < 0) continue;
        if (json.size() > 1) json += ',';
        json += "{\"id\":\"" + std::to_string(item->i_id) + "\",\"name\":" + quote(item->psz_name) + "}";
    }
    if (head) libvlc_track_description_list_release(head);
    return json + "]";
}

// The vmem output can include codec padding. Use the source's display aspect ratio.
std::string displaySize(libvlc_media_player_t* player) {
    auto media = libvlc_media_player_get_media(player);
    if (!media) return "";
    libvlc_media_track_t** list = nullptr;
    const unsigned count = libvlc_media_tracks_get(media, &list);
    std::string size;
    for (unsigned i = 0; i < count; ++i) {
        if (list[i]->i_type != libvlc_track_video) continue;
        const auto video = list[i]->video;
        if (!video || !video->i_height || !video->i_width) continue;
        uint64_t width = video->i_width;
        if (video->i_sar_den && video->i_sar_num)
            width = (width * video->i_sar_num + video->i_sar_den / 2) / video->i_sar_den;
        if (width && width <= 16384 && video->i_height <= 16384)
            size = ",\"displayWidth\":" + std::to_string(width) + ",\"displayHeight\":" + std::to_string(video->i_height);
        break;
    }
    if (list) libvlc_media_tracks_release(list, count);
    libvlc_media_release(media);
    return size;
}

void monitor(libvlc_media_player_t* player) {
    std::string previousTracks;
    unsigned tick = 0;
    while (running) {
        const auto state = libvlc_media_player_get_state(player);
        if (state == libvlc_Error || state == libvlc_Ended || state == libvlc_Stopped) {
            report(state == libvlc_Ended && frames ? "{\"ended\":true}" : "{\"error\":true}");
            return;
        }
        auto time = std::max<int64_t>(0, libvlc_media_player_get_time(player));
        auto length = std::max<int64_t>(0, libvlc_media_player_get_length(player));
        std::string json = "{\"time\":" + std::to_string(time / 1000.) +
            ",\"duration\":" + std::to_string(length / 1000.) +
            ",\"seekable\":" + (libvlc_media_player_is_seekable(player) ? "true" : "false") +
            ",\"audioId\":\"" + std::to_string(libvlc_audio_get_track(player)) +
            "\",\"subtitleId\":\"" + std::to_string(libvlc_video_get_spu(player)) + "\"";
        if (tick++ % 4 == 0) {
            json += displaySize(player);
            auto available = ",\"audio\":" + tracks(libvlc_audio_get_track_description(player)) +
                ",\"subtitles\":" + tracks(libvlc_video_get_spu_description(player));
            if (previousTracks != available) json += available;
            previousTracks = available;
        }
        if (survey) {
            std::lock_guard<std::mutex> guard(readingsLock);
            if (!readings.empty()) {
                json += ",\"survey\":" + std::to_string(survey.load()) + ",\"readings\":[" + readings + "]";
                readings.clear();
            }
        }
        report(json + "}");
        Sleep(250);
    }
}
}

// The filter never copies audio or subtitle content to the UI. Batch readings
// so the audio thread never waits for the video pipe.
extern "C" __declspec(dllexport) void observeTiming(int64_t start, int64_t end,
        const void* data, unsigned bytes, bool floating) {
    const int active = survey.load();
    if (!active || start <= 0) return;
    int level = -1;
    if (data) {
        unsigned count = bytes / (floating ? 4 : 2);
        if (!count) return;
        double sum = 0;
        for (unsigned i = 0; i < count; ++i) {
            double v = floating ? static_cast<const float*>(data)[i] : static_cast<const int16_t*>(data)[i] / 32768.;
            sum += v * v;
        }
        level = static_cast<int>(std::min(1., std::sqrt(sum / count)) * 32768);
    }
    std::lock_guard<std::mutex> guard(readingsLock);
    if (active != survey || readings.size() > 16384) return;
    if (!readings.empty()) readings += ',';
    readings += "[" + std::to_string(start / 1000) + "," + std::to_string(end / 1000) +
                "," + std::to_string(level) + "]";
}

int main() {
    SetErrorMode(SEM_FAILCRITICALERRORS | SEM_NOGPFAULTERRORBOX);
    std::string url, agent, referer;
    int volume, background, onDemand;
    if (!std::getline(std::cin, url) || !std::getline(std::cin, agent) ||
        !std::getline(std::cin, referer) || !(std::cin >> volume >> background >> onDemand)) return 1;
    const char* args[] = {
        "--ignore-config", "--quiet", "--no-video-title-show", "--no-snapshot-preview",
        "--no-sub-autodetect-file", "--no-media-library", "--avcodec-hw=none",
        "--network-caching=1200", "--deinterlace=-1", "--deinterlace-mode=yadif",
        "--freetype-color=16777215", "--freetype-outline-thickness=4",
        background ? "--freetype-background-opacity=165" : "--freetype-background-opacity=0",
        "--audio-visual=ondatiming", "--sub-filter=ondacues"
    };
    auto vlc = libvlc_new(static_cast<int>(std::size(args)) - (onDemand ? 0 : 2), args);
    if (!vlc) return 2;
    libvlc_set_user_agent(vlc, "Onda Live", agent.c_str());
    auto media = libvlc_media_new_location(vlc, url.c_str());
    if (!media) return 3;
    if (!referer.empty()) libvlc_media_add_option(media, (":http-referrer=" + referer).c_str());
    auto player = libvlc_media_player_new_from_media(media);
    libvlc_media_release(media);
    if (!player) return 4;
    libvlc_video_set_callbacks(player, lockFrame, nullptr, display, nullptr);
    libvlc_video_set_format_callbacks(player, setup, [](void* packet) { _aligned_free(packet); });
    libvlc_audio_set_volume(player, volume);
    libvlc_audio_set_mute(player, volume == 0);
    if (libvlc_media_player_play(player) < 0) return 5;
    std::thread poll(monitor, player);
    std::string command;
    int64_t value;
    while (std::cin >> command >> value) {
        if (command == "pause") libvlc_media_player_set_pause(player, value != 0);
        if (command == "seek") libvlc_media_player_set_time(player, value);
        if (command == "volume") {
            libvlc_audio_set_volume(player, static_cast<int>(value));
            libvlc_audio_set_mute(player, value == 0);
        }
        if (command == "audio") libvlc_audio_set_track(player, static_cast<int>(value));
        if (command == "subtitle") libvlc_video_set_spu(player, static_cast<int>(value));
        if (command == "delay" && onDemand) {
            const bool ok = libvlc_video_set_spu_delay(player, value * 1000) == 0;
            report(ok ? "{\"delayMs\":" + std::to_string(libvlc_video_get_spu_delay(player) / 1000) + "}"
                      : "{\"delayFailed\":true}");
        }
        if (command == "survey" && onDemand) {
            std::lock_guard<std::mutex> guard(readingsLock);
            readings.clear();
            survey = static_cast<int>(value);
        }
    }
    running = false;
    poll.join();
    libvlc_media_player_stop(player);
    libvlc_media_player_release(player);
    libvlc_release(vlc);
    return 0;
}
