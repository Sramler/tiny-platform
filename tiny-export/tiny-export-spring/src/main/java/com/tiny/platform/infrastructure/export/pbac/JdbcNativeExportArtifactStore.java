package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.infrastructure.export.core.NativeExportArtifactStore;
import java.io.*;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Bounded shared MySQL artifact storage; publication never exposes a node-local path. */
final class JdbcNativeExportArtifactStore implements NativeExportArtifactStore {
    private final JdbcTemplate jdbc;private final ObjectProvider<NativeExportArtifactFence> fences;
    private final long maxBytes;private final int chunkBytes;private final ZoneId storedZone;private final Clock clock;
    private record Stored(UUID id,UUID job,long lease,String state,String hash,long expected,int chunks,long stored,String manifest,Instant expiresAt){}
    JdbcNativeExportArtifactStore(DataSource source,ObjectProvider<NativeExportArtifactFence> fences,long maxBytes,int chunkBytes,ZoneId storedZone,Clock clock){
        if(chunkBytes<1024 || chunkBytes>1048576 || maxBytes<1024 || maxBytes>1073741824 || maxBytes>(long)chunkBytes*1024)throw new IllegalArgumentException("Bounded shared artifact size/chunk configuration required");
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(10);this.fences=fences;this.maxBytes=maxBytes;this.chunkBytes=chunkBytes;this.storedZone=Objects.requireNonNull(storedZone);this.clock=Objects.requireNonNull(clock);
    }
    @Override public Receipt stage(Write write,InputStream source,String expectedSha,long expectedSize)throws Exception{
        Objects.requireNonNull(source);valid(expectedSha,expectedSize);
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Shared artifact upload owns separately fenced chunks");
        UUID artifact=UUID.randomUUID();
        fences.getObject().write(write,NativeExportArtifactFence.Phase.UPLOAD,0,bound->{
            if(!Objects.equals(bound.artifactSha256(),expectedSha) || bound.artifactSize()!=expectedSize || bound.artifactId()!=null)throw new IllegalStateException("Staging receipt is not bound to this native lease");
            if(jdbc.update("INSERT INTO pbac_export_artifact(id,job_id,lease_token,state,expected_sha256,expected_size,expires_at) VALUES(?,?,?,'STAGING',?,?,?)",artifact.toString(),write.jobId().toString(),write.leaseToken(),expectedSha,expectedSize,LocalDateTime.ofInstant(bound.expiresAt(),storedZone))!=1)throw new IllegalStateException("Artifact staging receipt failed");
            if(jdbc.update("UPDATE pbac_export_job SET file_key=? WHERE id=? AND lease_token=? AND lease_owner=? AND file_key IS NULL AND status='RUNNING'",artifact.toString(),write.jobId().toString(),write.leaseToken(),write.leaseOwner().toString())!=1)throw new IllegalStateException("Artifact lost native job lease");return null;
        });
        MessageDigest whole=hash();long bytes=0;int sequence=0;var buffer=new byte[chunkBytes];
        while(true){int count=readChunk(source,buffer);if(count==0)break;if(bytes>expectedSize-count || sequence>=1024)throw new IOException("Artifact input exceeds declared byte/chunk budget");
            byte[] payload=Arrays.copyOf(buffer,count);String digest=HexFormat.of().formatHex(hash().digest(payload));int position=sequence;
            fences.getObject().write(write,NativeExportArtifactFence.Phase.UPLOAD,payload.length,bound->{
                if(!artifact.equals(bound.artifactId()))throw new IllegalStateException("Artifact staging binding changed");var record=stored(artifact,write.jobId(),true);validateWrite(record,write,expectedSha,expectedSize);
                if(record.chunks()!=position || record.stored()>expectedSize-payload.length)throw new IllegalStateException("Artifact sequence/size drift");
                if(jdbc.update("INSERT INTO pbac_export_artifact_chunk(artifact_id,sequence_no,sha256,payload) VALUES(?,?,?,?)",artifact.toString(),position,digest,payload)!=1)throw new IllegalStateException("Artifact chunk persistence failed");
                if(jdbc.update("UPDATE pbac_export_artifact SET chunk_count=chunk_count+1,stored_bytes=stored_bytes+? WHERE id=? AND chunk_count=? AND state='STAGING' AND lease_token=?",payload.length,artifact.toString(),position,write.leaseToken())!=1)throw new IllegalStateException("Artifact chunk CAS failed");return null;
            });whole.update(payload);bytes+=count;sequence++;
        }
        if(bytes!=expectedSize || !same(expectedSha,HexFormat.of().formatHex(whole.digest())))throw new IOException("Closed staging artifact digest/size mismatch");
        return new Receipt(artifact,write.jobId(),expectedSha,bytes,sequence);
    }
    @Override public Receipt seal(Write write,Receipt receipt,String manifestSha)throws Exception{
        valid(receipt.sha256(),receipt.size());if(manifestSha==null || !manifestSha.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Native ordered manifest digest required");
        return fences.getObject().write(write,NativeExportArtifactFence.Phase.PUBLISH,0,bound->{
            if(!receipt.jobId().equals(write.jobId()) || !receipt.artifactId().equals(bound.artifactId()) || !manifestSha.equals(bound.manifestSha256()))throw new IllegalStateException("Artifact publication provenance mismatch");
            var record=stored(receipt.artifactId(),write.jobId(),true);validateWrite(record,write,receipt.sha256(),receipt.size());verify(record,receipt);
            if(jdbc.update("UPDATE pbac_export_artifact SET state='SEALED',manifest_sha256=? WHERE id=? AND state='STAGING' AND lease_token=?",manifestSha,receipt.artifactId().toString(),write.leaseToken())!=1)throw new IllegalStateException("Artifact publication CAS failed");return receipt;
        });
    }
    @Override public void transfer(Read read,Receipt receipt,com.tiny.platform.infrastructure.export.core.NativeExportOutput destination)throws Exception{
        Objects.requireNonNull(destination);valid(receipt.sha256(),receipt.size());
        if(!read.jobId().equals(receipt.jobId()) || TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Native download owns each current authorization checkpoint");
        record Frame(byte[] payload,com.tiny.platform.infrastructure.export.core.NativeExportOutput.Checkpoint checkpoint){}
        MessageDigest whole=hash();long bytes=0;
        Instant fixedUntil=destination.finalOutputUntil();
        try {
        fences.getObject().read(read,bound->{verifyRead(bound,read,receipt);var record=stored(receipt.artifactId(),read.jobId(),false);if(!record.state().equals("SEALED") || !Objects.equals(record.manifest(),bound.manifestSha256()))throw new IllegalStateException("Native artifact is not published for this manifest");verify(record,receipt);return null;});
            if(fixedUntil==null||!clock.instant().isBefore(fixedUntil))throw new IOException("Output certificate expired");
            for(int n=0;n<receipt.chunks();n++){int position=n;
                Frame frame=fences.getObject().read(read,bound->{
                    verifyRead(bound,read,receipt);var record=stored(receipt.artifactId(),read.jobId(),false);
                    if(!record.state().equals("SEALED") || !Objects.equals(record.manifest(),bound.manifestSha256()) || record.chunks()!=receipt.chunks())throw new IllegalStateException("Published artifact receipt drift");
                    if(bound.checkedAt()==null||bound.outputUntil()==null||bound.outputUntil().isAfter(bound.expiresAt()))throw new IllegalStateException("Trusted output deadline missing");
                    Instant until=bound.outputUntil().isBefore(fixedUntil)?bound.outputUntil():fixedUntil;
                    byte[] data=chunk(receipt.artifactId(),position);
                    return new Frame(data,new com.tiny.platform.infrastructure.export.core.NativeExportOutput.Checkpoint(bound.checkedAt(),until,data.length));
                });
                if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Network output cannot retain database transaction");
                if(!clock.instant().isBefore(frame.checkpoint().outputUntil()))throw new IOException("Output checkpoint expired before write");
                destination.write(frame.payload(),frame.checkpoint());whole.update(frame.payload());bytes+=frame.payload().length;
            }
            if(bytes!=receipt.size() || !same(receipt.sha256(),HexFormat.of().formatHex(whole.digest())))throw new IOException("Transferred artifact digest/size mismatch");
            if(!clock.instant().isBefore(fixedUntil))throw new IOException("Final output deadline expired");
            destination.finish();
        } catch(Exception failure){destination.cancel(failure);throw failure;}
    }

    private Stored stored(UUID artifact,UUID job,boolean write){
        var rows=jdbc.query("SELECT id,job_id,lease_token,state,expected_sha256,expected_size,chunk_count,stored_bytes,manifest_sha256,expires_at FROM pbac_export_artifact WHERE id=? AND job_id=? "+(write?"FOR UPDATE":"FOR SHARE"),(rs,n)->new Stored(UUID.fromString(rs.getString(1)),UUID.fromString(rs.getString(2)),rs.getLong(3),rs.getString(4),rs.getString(5),rs.getLong(6),rs.getInt(7),rs.getLong(8),rs.getString(9),rs.getObject(10,LocalDateTime.class).atZone(storedZone).toInstant()),artifact.toString(),job.toString());
        if(rows.size()!=1 || !clock.instant().isBefore(rows.getFirst().expiresAt()))throw new IllegalStateException("Native artifact unavailable or expired");return rows.getFirst();
    }
    private byte[] chunk(UUID artifact,int sequence){
        var rows=jdbc.query("SELECT sha256,payload FROM pbac_export_artifact_chunk WHERE artifact_id=? AND sequence_no=? FOR SHARE",(rs,n)->{
            String expected=rs.getString(1);byte[] payload=rs.getBytes(2);
            if(payload==null || payload.length<1 || payload.length>chunkBytes || !same(expected,HexFormat.of().formatHex(hash().digest(payload))))throw new IllegalStateException("Native artifact chunk digest/budget mismatch");return payload;
        },artifact.toString(),sequence);
        if(rows.size()!=1)throw new IllegalStateException("Native artifact sequence missing");return rows.getFirst();
    }
    private void verify(Stored record,Receipt receipt){
        if(record.expected()!=receipt.size() || record.stored()!=receipt.size() || record.chunks()!=receipt.chunks() || !same(record.hash(),receipt.sha256()))throw new IllegalStateException("Native artifact size/manifest receipt mismatch");
        Long count=jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_artifact_chunk WHERE artifact_id=?",Long.class,receipt.artifactId().toString());if(count==null || count!=receipt.chunks())throw new IllegalStateException("Extra or missing native artifact chunks");
        MessageDigest whole=hash();long bytes=0;for(int n=0;n<record.chunks();n++){byte[] payload=chunk(record.id(),n);whole.update(payload);bytes+=payload.length;}
        if(bytes!=receipt.size() || !same(receipt.sha256(),HexFormat.of().formatHex(whole.digest())))throw new IllegalStateException("Native artifact whole-file digest mismatch");
    }
    private static void validateWrite(Stored record,Write write,String sha,long size){if(!record.job().equals(write.jobId()) || record.lease()!=write.leaseToken() || !record.state().equals("STAGING") || !same(record.hash(),sha) || record.expected()!=size)throw new IllegalStateException("Artifact write exceeds original native lease/input");}
    private static void verifyRead(NativeExportArtifactFence.Bound bound,Read read,Receipt receipt){if(!receipt.jobId().equals(read.jobId()) || !Objects.equals(bound.artifactId(),receipt.artifactId()) || !same(bound.artifactSha256(),receipt.sha256()) || bound.artifactSize()!=receipt.size())throw new IllegalStateException("Current download certificate does not cover this artifact");}
    private void valid(String sha,long size){if(sha==null || !sha.matches("[a-f0-9]{64}") || size<1 || size>maxBytes)throw new IllegalArgumentException("Bounded native artifact declaration required");}
    private static int readChunk(InputStream source,byte[] buffer)throws IOException{int count=0;while(count<buffer.length){int n=source.read(buffer,count,buffer.length-count);if(n<0)break;if(n==0){int one=source.read();if(one<0)break;buffer[count++]=(byte)one;}else count+=n;}return count;}
    private static boolean same(String left,String right){if(left==null || right==null || !left.matches("[a-f0-9]{64}") || !right.matches("[a-f0-9]{64}"))return false;return MessageDigest.isEqual(HexFormat.of().parseHex(left),HexFormat.of().parseHex(right));}
    private static MessageDigest hash(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
