"""Regression tests for the system UI states observed on fresh emulators."""
import unittest
from unittest.mock import MagicMock, call, patch
from xml.etree import ElementTree as ET

from device_smoke import document_grid_folder, fullscreen_education_action, restore_episode_toolbar_portrait


class EmulatorSystemUiTest(unittest.TestCase):
    def test_restore_real_portrait_before_clearing_forced_rotation(self):
        sequence = MagicMock()
        with patch("device_smoke.shell", sequence.shell), patch("device_smoke.wait_for_rotation", sequence.wait):
            restore_episode_toolbar_portrait()
        self.assertEqual(sequence.mock_calls, [
            call.shell("wm", "fixed-to-user-rotation", "enabled"),
            call.shell("settings", "put", "system", "accelerometer_rotation", "0"),
            call.shell("settings", "put", "system", "user_rotation", "0"),
            call.shell("wm", "user-rotation", "lock", "0"),
            call.wait(0, "episode toolbar forced portrait cleanup"),
            call.shell("wm", "size", "reset"),
            call.shell("wm", "density", "reset"),
            call.shell("settings", "put", "system", "font_scale", "1.0"),
            call.shell("wm", "fixed-to-user-rotation", "default"),
            call.shell("wm", "user-rotation", "lock", "0"),
            call.wait(0, "episode toolbar normal-policy portrait cleanup"),
        ])

    def test_restore_normal_policy_on_timeout_without_suppressing_failure(self):
        with patch("device_smoke.shell") as shell, patch("device_smoke.wait_for_rotation", side_effect=RuntimeError("no portrait frame")):
            with self.assertRaisesRegex(RuntimeError, "no portrait frame"):
                restore_episode_toolbar_portrait()
        shell.assert_any_call("wm", "fixed-to-user-rotation", "default")

    def test_open_download_child_without_selecting_storage_root(self):
        tree = ET.fromstring("""
          <hierarchy>
            <node package="com.google.android.documentsui" text="Download" enabled="true"/>
            <node package="com.google.android.documentsui" resource-id="com.google.android.documentsui:id/item_root"
                text="Download" clickable="true" enabled="false"/>
            <node package="com.google.android.documentsui" resource-id="com.google.android.documentsui:id/item_root"
                bounds="[551,1153][1016,1280]" clickable="true" enabled="true">
              <node package="com.google.android.documentsui" text="Download" enabled="true" clickable="false"/>
            </node>
          </hierarchy>
        """)
        row = document_grid_folder(tree, ["Downloads", "Download"])
        self.assertEqual(row.get("bounds"), "[551,1153][1016,1280]")
        self.assertIsNone(document_grid_folder(tree, ["Some other folder"]))

    def test_dismiss_only_first_use_android_fullscreen_education(self):
        tip = ET.fromstring("""
          <hierarchy>
            <node package="android" text="Viewing full screen" enabled="true"/>
            <node package="android" text="Got it" enabled="true" clickable="true"/>
          </hierarchy>
        """)
        self.assertEqual(fullscreen_education_action(tip).get("text"), "Got it")
        unrelated = ET.fromstring("""
          <hierarchy>
            <node package="android" text="Pixel Launcher isn't responding" enabled="true"/>
            <node package="android" text="Got it" enabled="true" clickable="true"/>
            <node package="io.github.devayesh.popcorn" text="Viewing full screen" enabled="true"/>
          </hierarchy>
        """)
        self.assertIsNone(fullscreen_education_action(unrelated))


if __name__ == "__main__":
    unittest.main()
