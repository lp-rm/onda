// Observe audio levels and subtitle times on the same VLC playback clock.
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <winsock2.h>
#include <windows.h>
using ssize_t = SSIZE_T;
#define poll WSAPoll
#define __PLUGIN__
#define MODULE_STRING "ondatiming"
#include <vlc_common.h>
#include <vlc_block.h>
#include <vlc_subpicture.h>
#include <vlc_filter.h>
#include <vlc_plugin.h>

using Observe = void (*)(int64_t, int64_t, const void*, unsigned, bool);
static const auto observe = reinterpret_cast<Observe>(GetProcAddress(GetModuleHandle(nullptr), "observeTiming"));

static int openAudio(vlc_object_t* obj) {
    auto f = reinterpret_cast<filter_t*>(obj);
    auto codec = f->fmt_in.audio.i_format;
    if (!observe || (codec != VLC_CODEC_FL32 && codec != VLC_CODEC_S16N)) return VLC_EGENERIC;
    f->fmt_out.audio = f->fmt_in.audio;
    f->pf_audio_filter = [](filter_t* filter, block_t* b) {
        if (b) observe(b->i_pts, 0, b->p_buffer, static_cast<unsigned>(b->i_buffer),
                       filter->fmt_in.audio.i_format == VLC_CODEC_FL32);
        return b;
    };
    return VLC_SUCCESS;
}

static int openSubtitles(vlc_object_t* obj) {
    if (!observe) return VLC_EGENERIC;
    auto f = reinterpret_cast<filter_t*>(obj);
    f->pf_sub_filter = [](filter_t*, subpicture_t* sub) {
        if (sub && sub->b_subtitle && sub->i_stop > sub->i_start)
            observe(sub->i_start, sub->i_stop, nullptr, 0, false);
        return sub;
    };
    return VLC_SUCCESS;
}

vlc_module_begin()
    // libVLC reserves the audio-filter slot for its own equalizer.
    set_capability("visualization", 0)
    set_callbacks(openAudio, nullptr)
    add_submodule()
    add_shortcut("ondacues")
    set_capability("sub filter", 0)
    set_callbacks(openSubtitles, nullptr)
vlc_module_end()
