package com.tiny.platform.infrastructure.export.pbac;
import java.nio.file.*;import java.nio.file.attribute.*;import java.io.*;import java.util.*;
import org.junit.jupiter.api.*;import static org.junit.jupiter.api.Assertions.*;
class NativeExportFilesReservationTest {
 Path root;NativeExportFiles files;
 @BeforeEach void setup()throws Exception{root=Files.createTempDirectory("native-export-reservation-",PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))).toRealPath();files=new NativeExportFiles(root,1024,3072);}
 @AfterEach void close()throws Exception{try(var walk=Files.walk(root)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
 @Test void activeFileBytesAreAlreadyCoveredByFullReservationAndCannotBeDoubleCounted()throws Exception{var a=files.create();var b=files.create();a.output().write(new byte[1024]);b.output().write(new byte[1024]);var c=files.create();c.output().write(new byte[1024]);assertThrows(IOException.class,()->files.create());a.close();b.close();c.close();try(var paths=Files.list(root)){assertEquals(3072,paths.mapToLong(p->{try{return Files.size(p);}catch(IOException e){throw new java.io.UncheckedIOException(e);}}).sum());}}
 @Test void unreservedCrashResidueStillConsumesNodeCapacity()throws Exception{Path old=root.resolve(UUID.randomUUID()+".staged.xlsx");Files.write(old,new byte[1024],StandardOpenOption.CREATE_NEW);Files.setPosixFilePermissions(old,PosixFilePermissions.fromString("rw-------"));var a=files.create();a.output().write(new byte[1024]);var b=files.create();b.output().write(new byte[1024]);assertThrows(IOException.class,()->files.create());a.close();b.close();}
 @Test void overFileBudgetFailsBeforeAnyOversizedWriteReachesDisk()throws Exception{var pending=files.create();assertThrows(IOException.class,()->pending.output().write(new byte[1025]));pending.close();try(var paths=Files.list(root)){assertEquals(0,Files.size(paths.findFirst().orElseThrow()));}}
 @Test void unregisterablePrivateEntryCannotBeIgnoredToGainCapacity()throws Exception{Path unknown=root.resolve("unregistered.bin");Files.write(unknown,new byte[1],StandardOpenOption.CREATE_NEW);Files.setPosixFilePermissions(unknown,PosixFilePermissions.fromString("rw-------"));assertThrows(IOException.class,()->files.create());}
}
