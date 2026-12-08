<div align="center">

# CloverLink

[简体中文](README.md) | English

Manage your Android phones and tablets from Home Assistant.

</div>

CloverLink connects Android phones and tablets to Home Assistant through ESPHome, so you can repurpose old devices as clocks, music players, or smart control panels.

Supports **Android 5.0 (API 21) and later**.

- **Diagnostics:** connectivity, IP address, battery level and status, charging, and external power.
- **Music:** play HTTP(S) audio and control pause, resume, stop, volume, and mute. Separate entities report track title and duration. No video, cover art, or in-player progress bar.
- **Display:** adjust brightness, toggle automatic brightness, or turn the screen on and off.
- **Connection:** mDNS discovery, optional Noise encryption, and an opt-in start-on-boot setting. The Android UI and entity labels follow the device language (Chinese or English).

## Quick start

1. Install `cloverlink.apk`, open **CloverLink**, and choose **Save and start**.
2. On the same trusted LAN, open **Settings → Devices & services** in Home Assistant and add the discovered ESPHome device. You can also enter the phone's IP and port `6053` manually.
3. Grant **Modify system settings** to control screen brightness, or enable **Device Admin** to turn the screen on and off. Enable Noise on shared networks and do not expose the port to the public internet.

## Screenshots

**Home Assistant device page:** player, screen brightness, track sensors, and diagnostics.

<img src="assets/home-assistant-device.png" alt="CloverLink player, screen brightness, and diagnostics in Home Assistant" width="720">

**Automation example:** turn the phone's brightness light on or off based on the ceiling light's state.

<img src="assets/home-assistant-brightness-automation.png" alt="Home Assistant automation controlling the phone screen brightness" width="720">

## Documentation

- [Installation and Home Assistant setup](docs/setup_en.md)
- [Build, test, and release checklist (Chinese)](docs/development.md)
- [Architecture and ESPHome entity contract (Chinese)](docs/architecture.md)
- [Permissions, security, and data (Chinese)](docs/security.md)
- [Changelog](CHANGELOG.md)

## Acknowledgements

Thanks to ESPHome and Home Assistant for the protocol and integration.
