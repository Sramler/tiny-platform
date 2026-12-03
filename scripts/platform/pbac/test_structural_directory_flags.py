import unittest
from structural_directory_governance import hidden_flag

class MySqlBitFlags(unittest.TestCase):
    def test_mysql_json_bit_zero_is_not_hidden(self):
        self.assertFalse(hidden_flag('base64:type16:AA=='))

    def test_mysql_json_bit_one_remains_hidden(self):
        self.assertTrue(hidden_flag('base64:type16:AQ=='))

    def test_invalid_or_missing_values_reject(self):
        for value in (None,2,'false','','base64:type16:Ag=='):
            with self.subTest(value=value),self.assertRaises(ValueError):
                hidden_flag(value)

    def test_numeric_and_boolean_flags(self):
        for value in (False,0):self.assertFalse(hidden_flag(value))
        for value in (True,1):self.assertTrue(hidden_flag(value))

if __name__=='__main__':unittest.main()
