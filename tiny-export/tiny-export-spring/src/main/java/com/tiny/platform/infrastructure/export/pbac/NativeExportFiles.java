package com.tiny.platform.infrastructure.export.pbac;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.util.*;

/** Private immutable artifact storage. Only server UUID keys, never DTO or projection paths, reach the filesystem. */
final class NativeExportFiles {
    private static final Set<PosixFilePermission> FILE_MODE=Set.of(PosixFilePermission.OWNER_READ,PosixFilePermission.OWNER_WRITE);
    private static final Set<PosixFilePermission> DIRECTORY_MODE=Set.of(PosixFilePermission.OWNER_READ,PosixFilePermission.OWNER_WRITE,PosixFilePermission.OWNER_EXECUTE);
    private final Path directory;private final long maxBytes;private final long nodeBudget;private final java.util.concurrent.ConcurrentMap<UUID,Boolean> reservations=new java.util.concurrent.ConcurrentHashMap<>();
    record Staged(UUID key,String sha256,long size){}
    final class Pending implements AutoCloseable {
        private final UUID key;private final FileChannel channel;private final OutputStream output;private boolean closed;
        private Pending(UUID key,FileChannel channel){this.key=key;this.channel=channel;var target=Channels.newOutputStream(channel);this.output=new OutputStream(){long written;@Override public void write(int value)throws IOException{reserve(1);target.write(value);}@Override public void write(byte[] bytes,int offset,int count)throws IOException{Objects.checkFromIndexSize(offset,count,bytes.length);reserve(count);target.write(bytes,offset,count);}private void reserve(int bytes)throws IOException{if(bytes<0 || written>maxBytes-bytes)throw new IOException("Export artifact byte budget exceeded");written+=bytes;}@Override public void flush()throws IOException{target.flush();}@Override public void close()throws IOException{Pending.this.close();}};}
        UUID key(){return key;}OutputStream output(){return output;}
        @Override public void close()throws IOException{if(!closed){closed=true;try{if(channel.isOpen())channel.force(true);}finally{channel.close();}}}
    }
    static final class Verified implements AutoCloseable {
        private final FileChannel channel;private final long size;private final String sha;
        Verified(FileChannel channel,long size,String sha){this.channel=channel;this.size=size;this.sha=sha;}
        InputStream input(){return Channels.newInputStream(channel);}
        int read(byte[] buffer)throws IOException{return channel.read(ByteBuffer.wrap(buffer));}long size(){return size;}String sha256(){return sha;}
        @Override public void close()throws IOException{channel.close();}
    }
    long maximumBytes() { return maxBytes; }
    NativeExportFiles(Path directory,long maxBytes)throws IOException{this(directory,maxBytes,Math.multiplyExact(maxBytes,2));}
    NativeExportFiles(Path directory,long maxBytes,long nodeBudget)throws IOException{
        if(nodeBudget<maxBytes||nodeBudget>10_737_418_240L)throw new IllegalArgumentException("Bounded node staging reservation required");this.nodeBudget=nodeBudget;
        if(maxBytes<1024 || maxBytes>1073741824)throw new IllegalArgumentException("Bounded native artifact budget required");
        this.directory=directory.toAbsolutePath().normalize();this.maxBytes=maxBytes;
        if(Files.exists(this.directory,LinkOption.NOFOLLOW_LINKS)){
            if(!Files.isDirectory(this.directory,LinkOption.NOFOLLOW_LINKS) || !Files.getPosixFilePermissions(this.directory,LinkOption.NOFOLLOW_LINKS).equals(DIRECTORY_MODE))throw new IOException("Private export directory mode 0700 required");
        }else Files.createDirectories(this.directory,PosixFilePermissions.asFileAttribute(DIRECTORY_MODE));
        if(!this.directory.toRealPath().equals(this.directory) || !Files.getOwner(this.directory,LinkOption.NOFOLLOW_LINKS).getName().equals(System.getProperty("user.name")))throw new IOException("Owned canonical private export directory required");
    }
    synchronized Pending create()throws IOException{
        UUID key=UUID.randomUUID();Path path=pending(key);
        long existing=0;try(var entries=Files.list(directory)){for(Path entry:entries.toList()){verifyPrivate(entry);String name=entry.getFileName().toString();if(!name.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\\.(pending|staged)\\.xlsx"))throw new IOException("Unregistered private staging entry");UUID entryKey=UUID.fromString(name.substring(0,36));if(!reservations.containsKey(entryKey))existing=Math.addExact(existing,Files.size(entry));}}
        long reserved=Math.multiplyExact((long)reservations.size()+1,maxBytes);if(existing>nodeBudget-reserved)throw new IOException("Node private staging capacity exhausted");
        reservations.put(key,Boolean.TRUE);
        try{var channel=FileChannel.open(path,Set.of(StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS),PosixFilePermissions.asFileAttribute(FILE_MODE));return new Pending(key,channel);}catch(IOException failure){reservations.remove(key);throw failure;}
    }
    Staged finishStaging(UUID key)throws IOException{
        Path source=pending(key),target=staged(key);verifyPrivate(source);
        if(Files.exists(target,LinkOption.NOFOLLOW_LINKS))throw new IOException("Native artifact already staged");
        long size=Files.size(source);if(size<1 || size>maxBytes)throw new IOException("Native artifact byte budget exceeded");
        String hash;try(var channel=FileChannel.open(source,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)){hash=digest(channel,size);}
        Files.move(source,target,StandardCopyOption.ATOMIC_MOVE);verifyPrivate(target);return new Staged(key,hash,size);
    }
    Verified open(UUID key,String expectedHash,long expectedSize)throws IOException{
        if(expectedHash==null || !expectedHash.matches("[a-f0-9]{64}") || expectedSize<1 || expectedSize>maxBytes)throw new IOException("Complete native publication receipt required");
        Path path=staged(key);verifyPrivate(path);
        var channel=FileChannel.open(path,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS);
        try{
            if(channel.size()!=expectedSize || !MessageDigest.isEqual(HexFormat.of().parseHex(expectedHash),HexFormat.of().parseHex(digest(channel,expectedSize))))throw new IOException("Native artifact publication digest mismatch");
            channel.position(0);return new Verified(channel,expectedSize,expectedHash);
        }catch(Exception failure){channel.close();throw failure;}
    }
    synchronized void delete(UUID key)throws IOException{Files.deleteIfExists(pending(key));Files.deleteIfExists(staged(key));reservations.remove(key);}
    synchronized int reapStale(java.time.Clock clock)throws IOException{
        java.time.Instant cutoff=clock.instant().minus(java.time.Duration.ofHours(24));int deleted=0;
        try(var entries=Files.list(directory)){for(Path entry:entries.sorted().toList()){
            if(deleted>=16)break;String name=entry.getFileName().toString();
            if(!name.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\\.(pending|staged)\\.xlsx"))throw new IOException("Unregistered private staging entry requires explicit investigation");
            UUID key=UUID.fromString(name.substring(0,36));verifyPrivate(entry);
            if(!reservations.containsKey(key)&&Files.getLastModifiedTime(entry,LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff)){Files.delete(entry);deleted++;}
        }}return deleted;
    }
    private Path pending(UUID key){return path(key,".pending.xlsx");}private Path staged(UUID key){return path(key,".staged.xlsx");}
    private Path path(UUID key,String suffix){Objects.requireNonNull(key);Path path=directory.resolve(key.toString()+suffix).normalize();if(!Objects.equals(path.getParent(),directory))throw new IllegalArgumentException("Native artifact key escaped private directory");return path;}
    private void verifyPrivate(Path path)throws IOException{if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || !Files.getPosixFilePermissions(path,LinkOption.NOFOLLOW_LINKS).equals(FILE_MODE) || !Files.getOwner(path,LinkOption.NOFOLLOW_LINKS).getName().equals(System.getProperty("user.name")))throw new IOException("Owned native artifact mode 0600 required");}
    private static String digest(FileChannel channel,long size)throws IOException{
        final MessageDigest hash;try{hash=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
        channel.position(0);var buffer=ByteBuffer.allocate(65536);long observed=0;
        while(channel.read(buffer)>=0){buffer.flip();observed+=buffer.remaining();if(observed>size)throw new IOException("Artifact size changed while verifying");hash.update(buffer);buffer.clear();}
        if(observed!=size || channel.size()!=size)throw new IOException("Artifact size changed while verifying");return HexFormat.of().formatHex(hash.digest());
    }
}
