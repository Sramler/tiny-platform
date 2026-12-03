package com.tiny.platform.accesscontrol.adapter.web.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.util.*;

/** Explicit cross-module use inventory. Ownership and effective business grants are independent. */
public final class MenuUsageReferences {
    private MenuUsageReferences() {}
    public enum Usage { REFERENCE_PICKER }
    public record Reference(long targetMenuId,long apiEndpointId,Usage usage) {
        public Reference { if(targetMenuId<=0||apiEndpointId<=0||usage==null)throw new IllegalArgumentException("Explicit target page, API and usage required"); }
        @JsonAnySetter public void unknown(String key,Object value){throw new IllegalArgumentException("Unknown usage reference field");}
    }
    public record Incoming(long sourceMenuId,long targetMenuId,long apiEndpointId,Usage usage) {}
    public record Change(String expectedRevision,List<Reference> references) {
        public Change {
            if(expectedRevision==null||!expectedRevision.matches("0|[1-9][0-9]{0,17}")||references==null||references.size()>100||references.stream().anyMatch(Objects::isNull)||references.stream().distinct().count()!=references.size())
                throw new IllegalArgumentException("Current revision and distinct bounded usage references required");
            references=List.copyOf(references);
        }
        @JsonAnySetter public void unknown(String key,Object value){throw new IllegalArgumentException("Unknown usage reference command field");}
    }
    public record View(String revision,List<Reference> references,List<MenuView> targets,List<CarrierView> endpoints,List<Incoming> incoming,List<MenuView> sources,List<Reference> candidates) {
        public View {references=List.copyOf(references);targets=List.copyOf(targets);endpoints=List.copyOf(endpoints);incoming=List.copyOf(incoming);sources=List.copyOf(sources);candidates=List.copyOf(candidates);}
    }
}
