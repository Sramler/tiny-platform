package com.tiny.platform.infrastructure.export.core;

import java.math.BigDecimal;
import java.util.*;

/** Immutable, bounded request captured once before authorization or asynchronous handoff. */
public record NativeExportRequest(String fileName,int pageSize,List<Sheet> sheets) {
    public record Column(String title,String field,List<Column> children,Map<String,String> metadata) {
        public Column {
            if(title==null || title.isBlank() || title.length()>128)throw new IllegalArgumentException("Bounded export column title required");
            children=List.copyOf(children);metadata=Map.copyOf(metadata);
            if(children.isEmpty() && (field==null || !field.matches("[A-Za-z][A-Za-z0-9]{0,63}")))throw new IllegalArgumentException("Registered export leaf field required");
            if(!children.isEmpty() && field!=null)throw new IllegalArgumentException("Export group cannot select a field");
            if(!Set.of("sum","format").containsAll(metadata.keySet()) || metadata.values().stream().anyMatch(v->v.length()>128))throw new IllegalArgumentException("Unsupported column metadata");
        }
    }
    public record Sheet(String name,String dataset,Map<String,Object> filters,List<Column> columns,String aggregate,Map<String,Object> options) {
        public Sheet {
            if(name==null || name.isBlank() || name.length()>31 || name.chars().anyMatch(c->c<32 || "[]:*?/\\".indexOf(c)>=0))throw new IllegalArgumentException("Valid Excel sheet name required");
            if(!Set.of("user","demo_export_usage").contains(dataset))throw new IllegalArgumentException("Native registered dataset required");
            filters=freezeMap(filters,0);options=freezeMap(options,0);columns=List.copyOf(columns);
            if(columns.isEmpty())throw new IllegalArgumentException("Export columns required");
            if(aggregate!=null && !aggregate.matches("[A-Za-z][A-Za-z0-9_-]{0,63}"))throw new IllegalArgumentException("Registered aggregate key required");
        }
        public List<String> fields(){var result=new ArrayList<String>();for(var column:columns)leaves(column,result);return List.copyOf(result);}
        private static void leaves(Column column,List<String> result){if(column.children().isEmpty())result.add(column.field());else column.children().forEach(c->leaves(c,result));}
    }
    public NativeExportRequest {
        if(fileName==null || fileName.isBlank() || !fileName.equals(fileName.strip()) || fileName.length()>128 || fileName.chars().anyMatch(c->c<32 || c=='/' || c=='\\'))throw new IllegalArgumentException("Bounded export display name required");
        if(pageSize<1 || pageSize>10000)throw new IllegalArgumentException("Bounded export page size required");
        sheets=List.copyOf(sheets);
        if(sheets.isEmpty() || sheets.size()>4 || sheets.stream().map(Sheet::name).distinct().count()!=sheets.size())throw new IllegalArgumentException("Distinct export sheets required; maxSheets=4");
        record Node(Column column,int depth){} var pending=new ArrayDeque<Node>();int nodeCount=0;
        for(var sheet:sheets)for(var column:sheet.columns())pending.add(new Node(column,0));
        while(!pending.isEmpty()){var node=pending.removeFirst();if(node.depth()>8||++nodeCount>2048)throw new IllegalArgumentException("Bounded native header graph required");for(var child:node.column().children())pending.add(new Node(child,node.depth()+1));}
        if(sheets.stream().mapToInt(s->s.fields().size()).sum()>128)throw new IllegalArgumentException("Export column budget exceeded; maxTotalFields=128");
        for(var sheet:sheets)if(sheet.fields().size()!=new HashSet<>(sheet.fields()).size())throw new IllegalArgumentException("Duplicate leaf export field");
    }
    /** Exact forward-only web/storage protocol; no unknown property or historical alias is ignored. */
    public static NativeExportRequest fromDocument(Map<String,Object> document){
        Map<String,Object> request=object(document,Set.of("fileName","pageSize","sheets"));var sheets=new ArrayList<Sheet>();var nodes=new int[]{0};
        for(var entry:array(request.get("sheets"))){var sheet=object(entry,Set.of("name","dataset","filters","columns","aggregate","options"));
            var columns=array(sheet.get("columns")).stream().map(value->readColumn(value,0,nodes)).toList();Object aggregate=sheet.get("aggregate");
            sheets.add(new Sheet(text(sheet.get("name")),text(sheet.get("dataset")),object(sheet.get("filters"),null),columns,aggregate==null?null:text(aggregate),object(sheet.get("options"),null)));
        }
        Object page=request.get("pageSize");if(!(page instanceof Number number))throw new IllegalArgumentException("Native export integer page size required");
        return new NativeExportRequest(text(request.get("fileName")),new BigDecimal(number.toString()).intValueExact(),sheets);
    }
    private static Column readColumn(Object value,int depth,int[] nodes){
        if(depth>8 || ++nodes[0]>2048)throw new IllegalArgumentException("Bounded native export header required");
        var map=object(value,Set.of("title","field","children","metadata"));var metadata=new LinkedHashMap<String,String>();object(map.get("metadata"),null).forEach((key,entry)->metadata.put(key,text(entry)));
        Object field=map.get("field");return new Column(text(map.get("title")),field==null?null:text(field),array(map.get("children")).stream().map(child->readColumn(child,depth+1,nodes)).toList(),metadata);
    }
    @SuppressWarnings("unchecked") private static Map<String,Object> object(Object value,Set<String> exact){if(!(value instanceof Map<?,?> map) || map.keySet().stream().anyMatch(key->!(key instanceof String)) || exact!=null&&!map.keySet().equals(exact))throw new IllegalArgumentException("Exact native export object fields required");return (Map<String,Object>)map;}
    private static List<?> array(Object value){if(!(value instanceof List<?> list) || list.size()>2048)throw new IllegalArgumentException("Bounded native export array required");return list;}
    private static String text(Object value){if(!(value instanceof String text))throw new IllegalArgumentException("Native export text required");return text;}
    private static Map<String,Object> freezeMap(Map<String,Object> source,int depth){
        if(source==null)return Map.of();
        if(depth>6 || source.size()>64)throw new IllegalArgumentException("Bounded export filter object required");
        var result=new LinkedHashMap<String,Object>();
        source.forEach((key,value)->{if(key==null || !key.matches("[A-Za-z_][A-Za-z0-9_]{0,63}"))throw new IllegalArgumentException("Canonical export filter key required");result.put(key,freezeValue(value,depth+1));});
        return Collections.unmodifiableMap(result);
    }
    private static Object freezeValue(Object value,int depth){
        if(depth>6)throw new IllegalArgumentException("Export filter depth exceeded");
        if(value==null || value instanceof Boolean)return value;
        if(value instanceof String text){if(text.length()>4096)throw new IllegalArgumentException("Export filter value too long");return text;}
        if(value instanceof Number number){try{return new BigDecimal(number.toString());}catch(NumberFormatException bad){throw new IllegalArgumentException("Finite export number required",bad);}}
        if(value instanceof List<?> list){if(list.size()>256)throw new IllegalArgumentException("Export filter array too long");var copy=new ArrayList<Object>();for(var item:list)copy.add(freezeValue(item,depth+1));return Collections.unmodifiableList(copy);}
        if(value instanceof Map<?,?> map){var stringKeys=new LinkedHashMap<String,Object>();for(var entry:map.entrySet()){if(!(entry.getKey() instanceof String key))throw new IllegalArgumentException("Text export object key required");stringKeys.put(key,entry.getValue());}return freezeMap(stringKeys,depth);}
        throw new IllegalArgumentException("Only explicit JSON export filter values accepted");
    }
}
