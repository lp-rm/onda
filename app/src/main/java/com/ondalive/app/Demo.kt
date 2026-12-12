package com.ondalive.app

internal val DemoPlaylist = Playlist(
    id = "onda-demo",
    name = "Onda demo",
    channels = listOf(
        Channel(
            id = "onda-demo:live",
            name = "Live test feed",
            group = "Demo live",
            url = "https://demo.unified-streaming.com/k8s/live/scte35.isml/.m3u8"
        ),
        Channel(
            id = "onda-demo:animation",
            name = "Big Buck Bunny",
            group = "Demo clips",
            url = "https://storage.googleapis.com/exoplayer-test-media-0/BigBuckBunny_320x180.mp4"
        ),
        Channel(
            id = "onda-demo:hls",
            name = "HLS audio and captions",
            group = "Demo clips",
            url = "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8"
        )
    )
)
