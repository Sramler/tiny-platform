package com.tiny.platform.infrastructure.export.core;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/** Explicit owner-only temporary storage for both writer libraries, whose POI strategy is JVM-global. */
public final class PrivateTemporaryFiles {
    private static final ReentrantLock GLOBAL_WRITER=new ReentrantLock(true);
    private static final ThreadLocal<Scope> ACTIVE=new ThreadLocal<>();
    private final Path root;
    private final long budget;
    public PrivateTemporaryFiles(Path root,long maximumBytes)throws IOException {
        this.root=Objects.requireNonNull(root).toAbsolutePath().normalize();
        if(maximumBytes<1024||maximumBytes>1_073_741_824L)throw new IllegalArgumentException("Bounded private scratch budget required");
        budget=maximumBytes;
        if(!Files.exists(this.root,LinkOption.NOFOLLOW_LINKS))throw new IOException("Explicit private scratch directory must be provisioned");
        verifyDirectory(this.root);
        if(!this.root.equals(this.root.toRealPath()))throw new IOException("Scratch directory must not traverse a symbolic link");
    }
    public Scope enter()throws IOException,InterruptedException {
        if(ACTIVE.get()!=null)throw new IOException("Nested native writer scratch scope forbidden");
        if(!GLOBAL_WRITER.tryLock(1,TimeUnit.SECONDS))throw new IOException("Bounded private writer capacity is busy");
        try{verifyDirectory(root);reapExpiredScopes();long residual=0;try(var paths=Files.walk(root)){for(Path path:paths.toList()){if(Files.isSymbolicLink(path))throw new IOException("Private scratch contains symbolic link");if(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))residual=Math.addExact(residual,Files.size(path));}}if(residual>0)throw new IOException("Residual private scratch requires controlled recovery before generation");Path directory=Files.createTempDirectory(root,"writer-",PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));Scope scope=new Scope(directory,budget);ACTIVE.set(scope);return scope;}
        catch(Throwable failed){GLOBAL_WRITER.unlock();throw failed;}
    }
    private void reapExpiredScopes()throws IOException{
        java.time.Instant cutoff=java.time.Instant.now().minus(java.time.Duration.ofHours(24));
        try(var entries=Files.list(root)){for(Path entry:entries.toList()){
            if(!entry.getFileName().toString().matches("writer-[0-9]+"))throw new IOException("Unregistered private scratch entry");
            verifyDirectory(entry);if(!Files.getLastModifiedTime(entry,LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff))continue;
            java.util.List<Path> paths;try(var walk=Files.walk(entry)){paths=walk.sorted(Comparator.reverseOrder()).toList();}
            for(Path path:paths){if(Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS))verifyDirectory(path);else if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||!Files.getPosixFilePermissions(path,LinkOption.NOFOLLOW_LINKS).equals(PosixFilePermissions.fromString("rw-------"))||!Files.getOwner(path,LinkOption.NOFOLLOW_LINKS).getName().equals(System.getProperty("user.name")))throw new IOException("Owned scratch cleanup rejected");}
            for(Path path:paths)Files.delete(path);
        }}
    }
    /** Invoked by the private POI strategy; callers cannot supply a filesystem path. */
    public static Path createFile(String prefix,String suffix)throws IOException {
        Scope scope=current();scope.checkBudget();Path result=Files.createTempFile(scope.directory,safePrefix(prefix),safeSuffix(suffix),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));scope.verifyFile(result);scope.registered.add(result);return result;
    }
    /** Reserves physical bytes before writing; a failed write keeps its conservative reservation. */
    public static java.io.OutputStream boundedFileOutput(Path path,java.io.OutputStream output)throws IOException {
        Scope scope=current();Path owned=Objects.requireNonNull(path).toAbsolutePath().normalize();
        if(!scope.registered.contains(owned)||!scope.opened.add(owned))throw new IOException("Unregistered or reopened scratch output");
        scope.verifyFile(owned);if(Files.size(owned)!=0)throw new IOException("Scratch output must start empty");
        Objects.requireNonNull(output);
        return new java.io.OutputStream(){
            public void write(int value)throws IOException{scope.reserve(1);output.write(value);}
            public void write(byte[] bytes,int offset,int length)throws IOException{
                Objects.checkFromIndexSize(offset,length,bytes.length);scope.reserve(length);output.write(bytes,offset,length);
            }
            public void flush()throws IOException{currentOwned();output.flush();}
            public void close()throws IOException{currentOwned();output.close();}
            private void currentOwned()throws IOException{if(current()!=scope||scope.closed)throw new IOException("Scratch output ownership lost");}
        };
    }
    public static Path createDirectory(String prefix)throws IOException {
        Scope scope=current();scope.checkBudget();Path result=Files.createTempDirectory(scope.directory,safePrefix(prefix),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));verifyDirectory(result);return result;
    }
    public static Path directory()throws IOException {return current().directory;}
    public static void checkCurrentBudget()throws IOException {current().checkBudget();}
    private static Scope current()throws IOException {Scope scope=ACTIVE.get();if(scope==null||!GLOBAL_WRITER.isHeldByCurrentThread())throw new IOException("Private temporary output requires owned writer scope");return scope;}
    private static String safePrefix(String value)throws IOException {if(value==null||!value.matches("[A-Za-z0-9_.-]{1,80}"))throw new IOException("Untrusted temporary filename prefix");return value;}
    private static String safeSuffix(String value)throws IOException {if(value==null)return null;if(!value.matches("[A-Za-z0-9_.-]{0,32}"))throw new IOException("Untrusted temporary filename suffix");return value;}
    private static void verifyDirectory(Path path)throws IOException {
        if(!Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS)||!Files.getPosixFilePermissions(path,LinkOption.NOFOLLOW_LINKS).equals(PosixFilePermissions.fromString("rwx------"))||!Files.getOwner(path,LinkOption.NOFOLLOW_LINKS).getName().equals(System.getProperty("user.name")))throw new IOException("Writer scratch must be owner-only directory");
    }
    public static final class Scope implements AutoCloseable {
        private final Path directory;private final long budget;private boolean closed;
        private final java.util.Set<Path> registered=new java.util.HashSet<>(),opened=new java.util.HashSet<>();
        private long reservedBytes;
        private void reserve(int bytes)throws IOException{
            if(current()!=this||closed)throw new IOException("Scratch output ownership lost");
            if(bytes<0||bytes>budget-reservedBytes)throw new IOException("Private writer scratch exceeds configured byte budget");
            reservedBytes+=bytes;
        }
        private Scope(Path directory,long budget){this.directory=directory;this.budget=budget;}
        public void checkBudget()throws IOException {
            if(closed||ACTIVE.get()!=this)throw new IOException("Writer scratch scope no longer owned");
            long bytes=0;
            try(var paths=Files.walk(directory)){
                for(Path path:paths.toList()){
                    if(Files.isSymbolicLink(path))throw new IOException("Writer scratch symbolic link forbidden");
                    if(Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS))verifyDirectory(path);else{verifyFile(path);bytes=Math.addExact(bytes,Files.size(path));if(bytes>budget)throw new IOException("Private writer scratch exceeds configured byte budget");}
                }
            }
        }
        private void verifyFile(Path path)throws IOException {
            if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||!Files.getPosixFilePermissions(path,LinkOption.NOFOLLOW_LINKS).equals(PosixFilePermissions.fromString("rw-------"))||!Files.getOwner(path,LinkOption.NOFOLLOW_LINKS).getName().equals(System.getProperty("user.name")))throw new IOException("Writer scratch file must be owner-only");
        }
        public void close()throws IOException {
            if(closed)return;if(ACTIVE.get()!=this||!GLOBAL_WRITER.isHeldByCurrentThread())throw new IOException("Writer scratch scope cannot transfer threads");
            IOException failure=null;
            try(var paths=Files.walk(directory)){
                for(Path path:paths.sorted(Comparator.reverseOrder()).toList())try{Files.deleteIfExists(path);}catch(IOException error){if(failure==null)failure=error;else failure.addSuppressed(error);}
            }catch(IOException error){failure=error;}
            finally{closed=true;ACTIVE.remove();GLOBAL_WRITER.unlock();}
            if(failure!=null)throw failure;
        }
    }
}
