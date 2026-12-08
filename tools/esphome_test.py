"""Smoke-test the Android app with the ESPHome client used by Home Assistant."""
import argparse
import asyncio
import base64
import os
import secrets

from aioesphomeapi import APIClient, BinarySensorInfo, ColorMode, EntityCategory, LightInfo, MediaPlayerCommand, MediaPlayerState
from aioesphomeapi.core import InvalidEncryptionKeyAPIError, RequiresEncryptionAPIError

EXPECTED = {
    "ip": 1, "battery": 2, "battery_status": 3, "charging": 4, "plugged": 5,
    "player": 11, "media_duration": 13, "media_title": 14, "connectivity": 15,
}


async def check(host, port, psk, media_url, *, title=None, name=None, player_name=None,
                brightness_authorized=False, brightness_as_light=False, lock_authorized=False):
    expected = dict(EXPECTED)
    if brightness_authorized:
        if brightness_as_light:
            expected["screen_backlight"] = 16
        else:
            expected.update(brightness=6, auto_brightness=7)
    if lock_authorized:
        expected["screen"] = 8

    async def connect(key):
        client = APIClient(host, port, noise_psk=key, client_info="CloverLink smoke test")
        await asyncio.wait_for(client.connect(login=True), 12)
        return client

    if psk:
        try:
            plain = await connect(None)
        except RequiresEncryptionAPIError:
            print("Keyless setup probe correctly requires encryption")
        else:
            await plain.disconnect()
            raise AssertionError("Unexpected acceptance of a plaintext connection")

        try:
            wrong = await connect(base64.b64encode(secrets.token_bytes(32)).decode())
        except InvalidEncryptionKeyAPIError as exc:
            assert len(exc.received_mac or "") == 12, "Expected compact MAC in Noise hello"
            print("Wrong key rejected")
        else:
            await wrong.disconnect()
            raise AssertionError("Unexpected acceptance of a wrong key")

    client = await connect(psk)
    try:
        info = await client.device_info()
        assert info.api_encryption_supported == bool(psk) and info.project_name == "cloverlink.android", info
        entities, services = await client.list_entities_services()
        keys = {e.object_id: e.key for e in entities}
        assert keys == expected and not services, (keys, services)
        if "screen_backlight" in expected:
            light = next(e for e in entities if e.object_id == "screen_backlight")
            assert isinstance(light, LightInfo), light
            assert list(light.supported_color_modes) == [ColorMode.BRIGHTNESS], light
            assert len(light.effects) == 2 and light.effects[0] == "None", light
        connectivity = next(e for e in entities if e.object_id == "connectivity")
        assert isinstance(connectivity, BinarySensorInfo), connectivity
        assert connectivity.is_status_binary_sensor and connectivity.device_class == "connectivity", connectivity
        assert connectivity.entity_category == EntityCategory.DIAGNOSTIC, connectivity
        assert info.webserver_port == 0, info
        if name is not None:
            assert info.friendly_name == name, info
        if player_name is not None:
            actual = next(e.name for e in entities if e.object_id == "player")
            assert actual == player_name, actual
        watch = {}
        client.subscribe_states(lambda state: watch.update({state.key: state}))

        async def wait_for(predicate):
            for _ in range(100):
                if predicate(): return
                await asyncio.sleep(.1)
            raise AssertionError(f"Expected ESPHome update, got {watch}")

        await wait_for(lambda: all(key in watch for key in keys.values()))
        assert set(watch) == set(keys.values()), watch
        assert watch[connectivity.key].state and not watch[connectivity.key].missing_state
        ip, battery, charging = [watch[keys[k]].state for k in ("ip", "battery", "charging")]
        print(f"{'Noise' if psk else 'Plaintext'}/API {client.api_version}: {info.name} {info.model}, {len(entities)} entities; IP={ip} battery={battery}% charging={charging}")
        if media_url:
            player = keys["player"]
            await wait_for(lambda: watch[player].state is MediaPlayerState.IDLE)
            try:
                client.media_player_command(player, media_url=media_url)
                await wait_for(lambda: watch[player].state is MediaPlayerState.PLAYING)
                if title is not None:
                    await wait_for(lambda: watch[keys["media_title"]].state == title)
                client.media_player_command(player, command=MediaPlayerCommand.PAUSE)
                await wait_for(lambda: watch[player].state is MediaPlayerState.PAUSED)
                client.media_player_command(player, command=MediaPlayerCommand.MUTE)
                await wait_for(lambda: watch[player].muted)
                client.media_player_command(player, command=MediaPlayerCommand.UNMUTE)
                await wait_for(lambda: not watch[player].muted)
                client.media_player_command(player, command=MediaPlayerCommand.PLAY)
                await wait_for(lambda: watch[player].state is MediaPlayerState.PLAYING)
            finally:
                client.media_player_command(player, command=MediaPlayerCommand.STOP)
                await wait_for(lambda: watch[player].state is MediaPlayerState.IDLE)
            print("Audio playback, pause, mute, resume and stop passed")
    finally:
        await client.disconnect()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("host")
    parser.add_argument("--port", type=int, default=6053)
    parser.add_argument("--media-url", help="Direct URL of an audio test clip, preferably silent")
    parser.add_argument("--title", help="Expected media title for the test clip")
    parser.add_argument("--name", help="Expected ESPHome friendly device name")
    parser.add_argument("--player-name", help="Expected localized player entity name")
    parser.add_argument("--brightness-authorized", action="store_true", help="Expect brightness controls")
    parser.add_argument("--brightness-as-light", action="store_true", help="Expect a light instead of the brightness pair when authorized")
    parser.add_argument("--lock-authorized", action="store_true", help="Expect the screen switch")
    opts = parser.parse_args()
    psk = os.environ.get("CLOVERLINK_TEST_PSK")
    asyncio.run(check(opts.host, opts.port, psk, opts.media_url, title=opts.title, name=opts.name,
                      player_name=opts.player_name, brightness_authorized=opts.brightness_authorized,
                      brightness_as_light=opts.brightness_as_light, lock_authorized=opts.lock_authorized))
