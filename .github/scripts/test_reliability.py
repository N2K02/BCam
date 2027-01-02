"""Synthetic dumpsys regression cases; actual service/UI checks still run on the emulator."""
import unittest
from unittest.mock import patch
import reliability as r


class FocusTests(unittest.TestCase):
    def test_current_focus(self):
        text = "  mCurrentFocus=Window{f00 u0 com.example/.MainActivity}\n  mFocusedApp=ActivityRecord{old u0 com.other/.Main t4}\n"
        self.assertEqual(r.active_package(text, "mCurrentFocus"), ("com.example", True))

    def test_current_focus_other_package_does_not_match_prefix(self):
        text = "  mCurrentFocus=Window{f00 u0 com.example.other/.Main}\n"
        self.assertEqual(r.active_package(text, "mCurrentFocus"), ("com.example.other", True))

    def test_history_and_missing_fields_are_not_current(self):
        text = "  ActivityRecord{abc u0 com.example/.Main}\n  mLastFocusedApp=ActivityRecord{abc u0 com.example/.Main}"
        self.assertEqual(r.active_package(text, "mCurrentFocus"), (None, False))

    def test_explicit_null_never_falls_back(self):
        with patch.object(r, "shell", return_value="  mCurrentFocus=null") as call:
            self.assertIsNone(r.focus())
            call.assert_called_once_with("dumpsys window")

    def test_ambiguous_records_fail_closed(self):
        text = "  mCurrentFocus=Window{f00 u0 com.example/.Main}\n  mCurrentFocus=Window{f01 u0 com.other/.Main}"
        self.assertEqual(r.active_package(text, "mCurrentFocus"), (None, True))

    def test_full_window_then_top_resumed_when_current_field_unavailable(self):
        data = ["  mFocusedApp=ActivityRecord{abc u0 com.old/.Main}",
                "    topResumedActivity=ActivityRecord{def u0 com.example/.Main t1}"]
        with patch.object(r, "shell", side_effect=data):
            self.assertEqual(r.focus(), "com.example")

    def test_full_window_preferred_over_resumed_activity(self):
        with patch.object(r, "shell", return_value="  mCurrentFocus=Window{abc u0 com.android.launcher3/.Launcher}") as call:
            self.assertEqual(r.focus(), "com.android.launcher3")
            call.assert_called_once_with("dumpsys window")



class NeutralScreenshotTests(unittest.TestCase):
    def test_pixel_reader_checks_real_png_filter_types(self):
        import struct,zlib
        from neutral_screenshot import sample_png,validate_palette_samples,paeth
        width,height=40,100
        def chunk(tag,body):
            return struct.pack(">I",len(body))+tag+body+struct.pack(">I",zlib.crc32(tag+body))
        previous=bytes(width*3)
        filtered=bytearray()
        for y in range(height):
            color=23 if y<12 or y>=86 else 28
            row=bytes(v for x in range(width) for v in ([16]*3 if 12<=y<85 and x<15 else [color]*3))
            kind=y%5
            filtered.append(kind)
            for x,v in enumerate(row):
                a=row[x-3] if x>=3 else 0
                b=previous[x]
                c=previous[x-3] if x>=3 else 0
                pred=(0,a,b,(a+b)//2,paeth(a,b,c))[kind]
                filtered.append((v-pred)&255)
            previous=row
        header=struct.pack(">IIBBBBB",width,height,8,2,0,0,0)
        png=b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",header)+chunk(b"IDAT",zlib.compress(filtered))+chunk(b"IEND",b"")
        result=validate_palette_samples(sample_png(png))
        self.assertGreater(result["root_fraction"],.3)
        self.assertGreater(result["group_fraction"],.5)

    def test_neutral_groups_and_small_status_colors(self):
        from collections import Counter
        from neutral_screenshot import validate_palette_samples
        samples = {
            "header": Counter({(23,23,23):90,(244,244,244):8,(24,169,91):2}),
            "body": Counter({(16,16,16):55,(28,28,28):32,(244,244,244):10,(24,169,91):3}),
            "navigation": Counter({(32,32,32):51,(41,41,41):40,(54,54,54):4,(244,244,244):5}),
        }
        self.assertGreater(validate_palette_samples(samples)["root_fraction"],.5)
        body_scrim={k:v.copy() for k,v in samples.items()}
        body_scrim["body"]=Counter({(41,41,41):90,(16,16,16):10})
        with self.assertRaises(AssertionError):
            validate_palette_samples(body_scrim)
        for band in samples:
            changed={k:v.copy() for k,v in samples.items()}
            changed[band]=Counter({(13,17,31):90,(244,244,244):10})
            with self.assertRaises(AssertionError):
                validate_palette_samples(changed)

    def test_reject_broad_color_and_missing_card(self):
        from collections import Counter
        from neutral_screenshot import validate_palette_samples
        base={"header":Counter({(23,23,23):100}),"body":Counter({(16,16,16):95,(28,28,28):5}),
              "navigation":Counter({(32,32,32):100})}
        self.assertEqual(validate_palette_samples(base)["group_fraction"],.05)
        base["body"]=Counter({(16,16,16):65,(28,28,28):20,(48,92,166):15})
        with self.assertRaises(AssertionError):
            validate_palette_samples(base)
        base["body"]=Counter({(16,16,16):100})
        with self.assertRaises(AssertionError):
            validate_palette_samples(base)


if __name__ == "__main__":
    unittest.main()
