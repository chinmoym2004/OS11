# Sensor path coverage

OS11 only. AadiShield does not control sensors on stock Android; it links to Android's settings.

**Every path is untested.** The table follows acceptance test S03.

| Path | Phase | Result |
|---|---|---|
| Camera1, Camera2, CameraX | 2 | Untested |
| Native camera (NDK) | 2 | Untested |
| MediaRecorder video | 2 and 3 | Untested |
| AudioRecord, MediaRecorder audio | 3 | Untested |
| AAudio, including its direct path | 3 | Untested |
| WebRTC, browser, WebView | 3 | Untested |
| USB camera and microphone, Bluetooth microphone | 3 | Untested |
| Assistant and hotword | 3 | Untested |
| Intent to another camera app | 2 | Untested |
| Screen recording with audio | 3 | Untested |
| Accessibility services | 3 | Untested |
| Split screen, picture-in-picture | 2 | Untested |
| Cellular calls: incoming, outgoing, Bluetooth, screen off | 3 | Untested |
| Emergency calls | 3, lab only | Untested |

A path without a test counts as uncontrolled.
