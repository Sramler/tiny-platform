package com.tiny.platform.numbering.api;
import java.util.List;
/** Explicit immutable template selections; IDs use canonical strings across browser boundaries. */
public record DeriveNumberingTemplatesCommand(List<Selection> templates) {
    public DeriveNumberingTemplatesCommand { templates=List.copyOf(templates); if(templates.isEmpty()||templates.size()>100)throw new IllegalArgumentException("Select 1..100 templates"); }
    public record Selection(String templateRuleId,String templateVersionId) {
        public Selection { canonical(templateRuleId);canonical(templateVersionId); }
        private static void canonical(String value){if(value==null||!value.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical positive template ID required");try{Long.parseLong(value);}catch(NumberFormatException invalid){throw new IllegalArgumentException("Template ID overflow",invalid);}}
    }
}
