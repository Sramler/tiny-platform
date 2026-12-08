package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.infrastructure.export.core.NativeExportRequest;
import java.math.BigDecimal;
import java.util.*;

/** Only fenced, already-receipted selected values reach the writer; no asynchronous prefetch. */
final class NativeExportRowIterator implements Iterator<List<Object>> {
    static final int GENERATION_BATCH_ROWS = 384;
    private static final int GENERATION_BATCH_CELLS = 6_144;

    @FunctionalInterface interface Reader {List<JdbcNativeExportRows.Row> readAndReceipt(Long after,int limit,long offset,long manifestPosition);}
    private final Reader reader;private final List<String> fields;private final long maxRows;private final long offset;private final long pageLimit;
    private final Thread owner=Thread.currentThread();private Iterator<JdbcNativeExportRows.Row> buffered=Collections.emptyIterator();private Long after;
    private final int phaseRowLimit;
    private long returned,fetched;private boolean complete;private final Runnable onComplete;
    NativeExportRowIterator(NativeExportRequest.Sheet sheet,int requestedPageSize,long maxRows,Reader reader,Runnable onComplete){
        if(maxRows<1 || maxRows>1000000 || requestedPageSize<1 || requestedPageSize>10000)throw new IllegalArgumentException("Bounded native export row budget required");
        this.phaseRowLimit=Math.min(GENERATION_BATCH_ROWS,Math.max(1,GENERATION_BATCH_CELLS/sheet.fields().size()));this.reader=Objects.requireNonNull(reader);this.fields=sheet.fields();this.maxRows=maxRows;this.onComplete=Objects.requireNonNull(onComplete);
        Object mode=sheet.filters().get("__mode");if(mode!=null && !Set.of("page","all").contains(mode))throw new IllegalArgumentException("Registered native export selection mode required");
        if("page".equals(mode)){
            int page=integer(sheet.filters().get("__page"),1),size=integer(sheet.filters().get("__pageSize"),requestedPageSize);
            if(page<1 || size<1 || size>10000)throw new IllegalArgumentException("Bounded native current-page selection required");
            offset=Math.multiplyExact((long)(page-1),size);if(offset>1000000)throw new IllegalArgumentException("Native export page offset budget exceeded");pageLimit=size;
        }else {if(sheet.filters().containsKey("__page") || sheet.filters().containsKey("__pageSize"))throw new IllegalArgumentException("Page fields require explicit page selection mode");offset=0;pageLimit=Long.MAX_VALUE;}
    }
    @Override public boolean hasNext(){
        thread();if(buffered.hasNext())return true;if(complete)return false;
        if(fetched>=pageLimit){finish();return false;}
        // One extra query is allowed at the cap only to distinguish exactly-full from a truncated export.
        int limit=(int)Math.min(phaseRowLimit,Math.min(pageLimit-fetched,maxRows-fetched+1));
        List<JdbcNativeExportRows.Row> rows=List.copyOf(reader.readAndReceipt(after,limit,after==null?offset:0,fetched));
        if(rows.size()>limit || rows.stream().anyMatch(row->row.revision()<1))throw new IllegalStateException("Native row reader returned unbounded/unverified rows");
        if(rows.isEmpty()){finish();return false;}
        if(fetched+rows.size()>maxRows)throw new IllegalStateException("Native export row budget exceeded; truncation is prohibited");
        Long previous=after;for(var row:rows){if(previous!=null && row.id()>=previous)throw new IllegalStateException("Native export row cursor is not strictly ordered");previous=row.id();if(!row.selected().keySet().equals(new HashSet<>(fields)))throw new IllegalStateException("Native row selection differs from immutable authorized fields");}
        after=rows.getLast().id();fetched+=rows.size();buffered=rows.iterator();return true;
    }
    @Override public List<Object> next(){thread();if(!hasNext())throw new NoSuchElementException();var row=buffered.next();returned++;var values=new ArrayList<Object>(fields.size());for(String field:fields)values.add(row.selected().get(field));return Collections.unmodifiableList(values);}
    long rows(){return returned;}
    private void finish(){complete=true;onComplete.run();}
    private void thread(){if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException("Native export generation cancelled");if(Thread.currentThread()!=owner)throw new IllegalStateException("Native writer iterator cannot be handed to an unauthenticated prefetch thread");}
    private static int integer(Object value,int fallback){if(value==null)return fallback;if(!(value instanceof Number number))throw new IllegalArgumentException("Exact integer page control required");return new BigDecimal(number.toString()).intValueExact();}
}
