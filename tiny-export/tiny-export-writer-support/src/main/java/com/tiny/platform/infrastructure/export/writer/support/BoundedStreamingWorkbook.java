package com.tiny.platform.infrastructure.export.writer.support;

import com.tiny.platform.infrastructure.export.core.PrivateTemporaryFiles;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.zip.GZIPOutputStream;
import org.apache.poi.xssf.streaming.GZIPSheetDataWriter;
import org.apache.poi.xssf.streaming.SheetDataWriter;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

/** Native scratch writes have a physical byte reservation before every filesystem write. */
public final class BoundedStreamingWorkbook extends SXSSFWorkbook {
    public BoundedStreamingWorkbook(int window){super(window);setCompressTempFiles(true);}
    @Override protected SheetDataWriter createSheetDataWriter()throws IOException {
        if(isCompressTempFiles())return new GZIPSheetDataWriter(){
            @Override protected OutputStream decorateOutputStream(FileOutputStream output)throws IOException {
                return new GZIPOutputStream(PrivateTemporaryFiles.boundedFileOutput(getTempFile().toPath(),output));
            }
        };
        return new SheetDataWriter(){
            @Override protected OutputStream decorateOutputStream(FileOutputStream output)throws IOException {
                return PrivateTemporaryFiles.boundedFileOutput(getTempFile().toPath(),output);
            }
        };
    }
    @Override public void write(OutputStream output)throws IOException {writeAvoidingTempFiles(output);}
}
