import unittest
from condition_projection import validate_native


class NativePredicateContractTest(unittest.TestCase):
    def test_exact_registered_namespace(self):
        validate_native(dict(kind='equal',attribute=dict(namespace='RESOURCE',name='processKey'),expected=dict(kind='text',value='platform_config_change')),{'RESOURCE.processKey':'TEXT'})

    def test_wrong_source_alias_is_not_accepted(self):
        with self.assertRaises(ValueError):validate_native(dict(kind='equal',attribute=dict(source='RESOURCE',name='processKey'),expected=dict(kind='text',value='platform_config_change')),{'RESOURCE.processKey':'TEXT'})

    def test_numeric_wire_string_only(self):
        attrs={'RESOURCE.revision':'INTEGER'}
        for value in ('0','-9223372036854775808','9223372036854775807'):
            validate_native(dict(kind='equal',attribute=dict(namespace='RESOURCE',name='revision'),expected=dict(kind='integer',value=value)),attrs)
        for value in (1,'01','-0','9223372036854775808'):
            with self.assertRaises(ValueError):validate_native(dict(kind='equal',attribute=dict(namespace='RESOURCE',name='revision'),expected=dict(kind='integer',value=value)),attrs)

    def test_blank_text_and_unregistered_attribute_rejected(self):
        for value in ('',' x','x '):
            with self.assertRaises(ValueError):validate_native(dict(kind='equal',attribute=dict(namespace='RESOURCE',name='id'),expected=dict(kind='text',value=value)),{'RESOURCE.id':'TEXT'})
        with self.assertRaises(ValueError):validate_native(dict(kind='same',left=dict(namespace='RESOURCE',name='creatorId'),right=dict(namespace='SUBJECT',name='id')),{'SUBJECT.id':'TEXT'})

    def test_negation_retains_unknown_operand(self):
        validate_native(dict(kind='not',condition=dict(kind='equal',attribute=dict(namespace='RESOURCE',name='chain_id'),expected=dict(kind='text',value='0'))),{'RESOURCE.chain_id':'TEXT'})


if __name__=='__main__':unittest.main()
