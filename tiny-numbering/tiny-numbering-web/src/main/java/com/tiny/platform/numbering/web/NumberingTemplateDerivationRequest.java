package com.tiny.platform.numbering.web;

import com.tiny.platform.numbering.api.DeriveNumberingTemplatesCommand;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict transport adapter: stable IDs must arrive as strings, never coerced JSON numbers. */
final class NumberingTemplateDerivationRequest {
    private NumberingTemplateDerivationRequest() {}
    static final class InvalidSelection extends IllegalArgumentException { InvalidSelection(){super("Explicit canonical template selections required");} }
    static DeriveNumberingTemplatesCommand command(Map<String,Object> body) {
        if(body==null||!body.keySet().equals(Set.of("templates"))||!(body.get("templates") instanceof List<?> selections)||selections.isEmpty()||selections.size()>100)
            throw new InvalidSelection();
        var result=new ArrayList<DeriveNumberingTemplatesCommand.Selection>();
        for(Object selection:selections) {
            if(!(selection instanceof Map<?,?> row)||!row.keySet().equals(Set.of("templateRuleId","templateVersionId"))||!(row.get("templateRuleId") instanceof String rule)||!(row.get("templateVersionId") instanceof String version))
                throw new InvalidSelection();
            try {result.add(new DeriveNumberingTemplatesCommand.Selection(rule,version));} catch(IllegalArgumentException invalid){throw new InvalidSelection();}
        }
        return new DeriveNumberingTemplatesCommand(result);
    }
}
