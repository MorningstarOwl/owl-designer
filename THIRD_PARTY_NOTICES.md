# Third-party software and models

Owl Designer's own code is under the [MIT licence](LICENSE). The images and the web pages also carry work by others, under
their own licences.

## Not for commercial use

These two are free for a household, **not for a shop or a product you sell**:

- **The standard wake words** in the `owl-node` image (okay nabu, hey jarvis, hey mycroft, alexa, hey rhasspy) come with
  [pyopen-wakeword](https://github.com/rhasspy/pyopen-wakeword). [openWakeWord](https://github.com/dscripka/openWakeWord) by
  David Scripka, whose models these are, licenses its pre-trained models under
  [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/).
- **"Hey Nyx"** (`wake-words/hey_nyx/` and its copy in `nyx-phone/app/voice/wake/`; not in any image): trained on data with
  mixed licences, for personal, non-commercial use. See [wake-words/README.md](wake-words/README.md).

## In the owl-node image

The licence texts of what the image's build compiles are in the image, in `/opt/owl-node/licenses`. Packages from Ubuntu bring
theirs in `/usr/share/doc`. The exact versions are in [owl-node/Dockerfile](owl-node/Dockerfile).

| What | Licence | Source |
|---|---|---|
| SVT-JPEG-XS (`libSvtJpegxs`, `SvtJpegxsEncApp`, `SvtJpegxsDecApp`) | BSD-2-Clause-Patent | [OpenVisualCloud/SVT-JPEG-XS](https://github.com/OpenVisualCloud/SVT-JPEG-XS) |
| GStreamer's `svtjpegxs` plugin, from gst-plugins-bad | LGPL 2.1 or later | [gstreamer.freedesktop.org](https://gstreamer.freedesktop.org/src/gst-plugins-bad/) |
| GStreamer's `rsrtp` plugin, from gst-plugins-rs | MPL 2.0 (its Rust libraries: see its `Cargo.lock`) | [gstreamer/gst-plugins-rs](https://gitlab.freedesktop.org/gstreamer/gst-plugins-rs) |
| pyopen-wakeword, pymicro-wakeword, pymicro-features (the programs) | Apache 2.0 | [github.com/rhasspy](https://github.com/rhasspy) |
| PipeWire, GStreamer and its plugins, LADSPA plugins, Mesa, Python, … | as Ubuntu packages them, GPL and LGPL parts among them | [packages.ubuntu.com](https://packages.ubuntu.com/) |

H.264, H.265 and JPEG XS are covered by patents in some countries.

## In the designer's pages

| What | Licence | Source |
|---|---|---|
| React and React DOM 18.3.1 | MIT, © Facebook, Inc. and its affiliates | [facebook/react](https://github.com/facebook/react) |
| React Flow 11.11.4 | MIT, © webkid GmbH | [xyflow/xyflow](https://github.com/xyflow/xyflow) |

Both are used under the terms of the MIT licence: permission is granted, free of charge, to use, copy, modify, merge, publish,
distribute, sublicense and sell copies, provided the copyright notice and this permission notice are included; the software is
provided "as is", without warranty of any kind.

## Run beside it

`install.sh --hub` also starts two images made by others: [nmos-cpp](https://github.com/rhastie/build-nmos-cpp) (Apache 2.0)
and [MediaMTX](https://github.com/bluenviron/mediamtx) (MIT).
