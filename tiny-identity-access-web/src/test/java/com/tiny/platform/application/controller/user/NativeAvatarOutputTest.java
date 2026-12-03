package com.tiny.platform.application.controller.user;
import com.tiny.platform.identityaccess.application.port.NativeAvatarCommands;
import java.time.*;import java.util.*;import java.io.*;
import jakarta.servlet.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
/** Output protocol mechanics only; source/PDP and actual HTTP chain are independently tested. */
class NativeAvatarOutputTest {
 static class MutableClock extends Clock{Instant now=Instant.parse("2026-10-09T00:00:00Z");public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId z){return this;}public Instant instant(){return now;}}
 static class Output extends ServletOutputStream{boolean ready=true;WriteListener listener;int count;public boolean isReady(){return ready;}public void setWriteListener(WriteListener value){listener=value;}public void write(int value){count++;}public void write(byte[] value,int offset,int length){assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());count+=length;ready=false;}}
 static class Response extends MockHttpServletResponse{final Output output=new Output();public ServletOutputStream getOutputStream(){return output;}}
 NativeAvatarCommands commands;NativeAvatarController controller;MutableClock clock;MockHttpServletRequest request;Response response;UUID id;
 @BeforeEach void fixture(){commands=mock(NativeAvatarCommands.class);clock=new MutableClock();controller=new NativeAvatarController(commands,clock);request=new MockHttpServletRequest();request.setAsyncSupported(true);response=new Response();id=UUID.randomUUID();byte[] bytes=new byte[20000];when(commands.readOwn()).thenReturn(new NativeAvatarCommands.View("7","TENANT","11","7","1","1","ACTIVE",true,"image/png",bytes.length,"a".repeat(64),bytes,clock.instant().plusSeconds(5),id));when(commands.checkpointOutput(id)).thenAnswer(i->clock.instant().plusSeconds(1));}
 @Test void currentAuthorizationRunsBeforeMatchingEtagAndCacheAlwaysPrivate()throws Exception{request.addHeader("If-None-Match","\"TENANT:11:7:1:1:"+"a".repeat(64)+"\"");controller.readOwn(request,response);verify(commands).readOwn();verify(commands).checkpointOutput(id);verify(commands).closeOutput(id);assertEquals(304,response.getStatus());assertEquals("no-store, private",response.getHeader("Cache-Control"));assertEquals(0,response.output.count);}
 @Test void revokedCheckpointTerminatesSlowOutputAfterBoundedChunkWithoutFurtherBytes()throws Exception{controller.readOwn(request,response);assertTrue(request.isAsyncStarted());response.output.listener.onWritePossible();assertEquals(8192,response.output.count);clock.now=clock.now.plusMillis(100);when(commands.checkpointOutput(id)).thenThrow(new org.springframework.security.access.AccessDeniedException("original source revoked"));response.output.ready=true;assertThrows(org.springframework.security.access.AccessDeniedException.class,()->response.output.listener.onWritePossible());assertEquals(8192,response.output.count);assertTrue(((MockAsyncContext)request.getAsyncContext()).getDispatchedPath()==null);verify(commands).closeOutput(id);}
 @Test void originalAbsoluteDeadlineNeverExtendsWithCheckpointLease()throws Exception{controller.readOwn(request,response);clock.now=clock.now.plusSeconds(6);response.output.listener.onWritePossible();assertEquals(0,response.output.count);verify(commands).closeOutput(id);verify(commands,times(1)).checkpointOutput(id);}
 @Test void unknownOrCoercedDeletePayloadRejected(){var mapper=new tools.jackson.databind.ObjectMapper();assertThrows(RuntimeException.class,()->mapper.readValue("{\"commandId\":\""+id+"\",\"expectedRevision\":\"1\",\"userId\":8}",NativeAvatarController.Delete.class));assertThrows(RuntimeException.class,()->mapper.readValue("{\"commandId\":\""+id+"\",\"expectedRevision\":1}",NativeAvatarController.Delete.class));}
}
