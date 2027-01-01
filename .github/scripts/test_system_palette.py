import unittest
from collections import Counter
from neutral_screenshot import validate_palette_samples, parse_overlay_color

class SystemPaletteRegressionTest(unittest.TestCase):
    def test_android_lookup_is_strict(self):
        self.assertEqual((171,205,239),parse_overlay_color("#ffabcdef"))
        self.assertEqual((16,16,16),parse_overlay_color("0xff101010"))
        self.assertEqual((171,205,239),parse_overlay_color("@17170499 -> #ffabcdef"))
        self.assertEqual((16,16,16),parse_overlay_color("@2131165317 -> #ff101010"))
        for bad in ("@android:color/system_primary_dark","0x01060100","#88abcdef","#abc","garbage","@17170499","@17170499 -> #88abcdef","@17170499 -> #ffabcdef\n#ff101010","garbage -> #ffabcdef"):
            with self.assertRaises(AssertionError): parse_overlay_color(bad)
    def test_only_exact_bounded_selected_controls_are_allowed(self):
        role=(115,84,160)
        platform={"primary":(185,166,236),"selected":role}
        base={"header":Counter({(23,23,23):95,(230,230,230):5}),
              "body":Counter({(16,16,16):60,(28,28,28):30,(230,230,230):10}),
              "navigation":Counter({(32,32,32):80,role:15,(230,230,230):5})}
        validate_palette_samples(base,platform=platform)
        with self.assertRaises(AssertionError): validate_palette_samples(base)
        unknown=base.copy();unknown["navigation"]=Counter({(32,32,32):80,(116,84,160):15,(230,230,230):5})
        with self.assertRaises(AssertionError): validate_palette_samples(unknown,platform=platform)
        oversize=base.copy();oversize["navigation"]=Counter({(32,32,32):70,role:25,(230,230,230):5})
        with self.assertRaises(AssertionError): validate_palette_samples(oversize,platform=platform)
        tinted=base.copy();tinted["body"]=Counter({role:60,(28,28,28):30,(16,16,16):10})
        with self.assertRaises(AssertionError): validate_palette_samples(tinted,platform=platform)
if __name__=="__main__": unittest.main()
