package com.tiny.platform.application.controller.user;

import com.tiny.platform.accesscontrol.application.pbac.PolicyEpochReader;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.runtime.version.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.Duration;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.awaitility.Awaitility.await;

class AuthorizationEventsControllerTest {
    AuthorizationEventsController controller;
    @BeforeEach void setup() { controller=new AuthorizationEventsController(mock(RuntimeVersionStore.class),mock(PolicyEpochReader.class)); }
    @AfterEach void cleanup() { controller.close();TenantContext.clear(); }
    @Test void sessionAndResolvedScopeAreRequired() throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(get("/self/authorization/events")).andExpect(status().isUnauthorized());
        mvc.perform(get("/self/authorization/events").session(new MockHttpSession()).principal(()->"u")).andExpect(status().isForbidden());
    }
    @Test void emitsOnlyOpaqueHintsForTheServerResolvedScope() throws Exception {
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(7L);
        var result=MockMvcBuilders.standaloneSetup(controller).build()
            .perform(get("/self/authorization/events?tenantId=8").session(new MockHttpSession()).principal(()->"u"))
            .andExpect(status().isOk()).andExpect(request().asyncStarted())
            .andExpect(header().string("Cache-Control","no-store")).andReturn();
        // Spring Framework 7.1 emits a space after the SSE data field separator.
        assertEquals("event:recheck\ndata: {}\n\n",result.getResponse().getContentAsString());
        controller.committed(new RuntimeVersionChanged(RuntimeVersionKey.of("MENU_CONFIG",8L,"TENANT",8L)));
        await().during(Duration.ofMillis(400)).atMost(Duration.ofSeconds(2)).untilAsserted(()->
            assertEquals(1,result.getResponse().getContentAsString().split("event:recheck",-1).length-1));
        controller.committed(new RuntimeVersionChanged(RuntimeVersionKey.of("MENU_CONFIG",7L,"TENANT",7L)));
        await().atMost(Duration.ofSeconds(2)).untilAsserted(()->
            assertEquals(2,result.getResponse().getContentAsString().split("event:recheck",-1).length-1));
        assertFalse(result.getResponse().getContentAsString().contains("tenantId"));
    }
    @Test void limitsConnectionsPerSession() throws Exception {
        TenantContext.setActiveScopeType("PLATFORM");var session=new MockHttpSession();
        var mvc=MockMvcBuilders.standaloneSetup(controller).build();
        for(int i=0;i<4;i++)mvc.perform(get("/self/authorization/events").session(session).principal(()->"u")).andExpect(status().isOk());
        mvc.perform(get("/self/authorization/events").session(session).principal(()->"u")).andExpect(status().isTooManyRequests());
    }
    @Test void observesSharedVersionChangesWithoutAnInProcessEvent() throws Exception {
        controller.close();var store=mock(RuntimeVersionStore.class);
        var version=new java.util.concurrent.atomic.AtomicReference<>("one");
        when(store.find(any())).thenAnswer(call->{RuntimeVersionKey key=call.getArgument(0);
            return java.util.Optional.of(new RuntimeVersionSnapshot(1L,key,version.get(),1L,"test",null,null));});
        controller=new AuthorizationEventsController(store,mock(PolicyEpochReader.class));
        TenantContext.setActiveScopeType("PLATFORM");
        var result=MockMvcBuilders.standaloneSetup(controller).build().perform(
            get("/self/authorization/events").session(new MockHttpSession()).principal(()->"u")).andReturn();
        await().atMost(Duration.ofSeconds(2)).untilAsserted(()->verify(store,atLeastOnce()).find(any()));
        version.set("two");
        await().atMost(Duration.ofSeconds(4)).untilAsserted(()->
            assertEquals(2,result.getResponse().getContentAsString().split("event:recheck",-1).length-1));
    }
    @Test void rolledBackTransactionDoesNotEmitNotification() throws Exception {
        try(var context=new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            context.registerBean(org.springframework.transaction.event.TransactionalEventListenerFactory.class);
            context.registerBean("events",AuthorizationEventsController.class,()->controller);
            context.refresh();TenantContext.setActiveScopeType("PLATFORM");
            var result=MockMvcBuilders.standaloneSetup(controller).build().perform(
                get("/self/authorization/events").session(new MockHttpSession()).principal(()->"u")).andReturn();
            var event=new RuntimeVersionChanged(RuntimeVersionKey.of("AUTHORIZATION",null,"PLATFORM",null));
            org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                context.publishEvent(event);
                for(var callback:org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations())
                    callback.afterCompletion(org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK);
            } finally { org.springframework.transaction.support.TransactionSynchronizationManager.clear(); }
            await().during(Duration.ofMillis(400)).atMost(Duration.ofSeconds(2)).untilAsserted(()->
                assertEquals(1,result.getResponse().getContentAsString().split("event:recheck",-1).length-1));
            org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                context.publishEvent(event);
                for(var callback:org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations())
                    callback.afterCompletion(org.springframework.transaction.support.TransactionSynchronization.STATUS_COMMITTED);
            } finally { org.springframework.transaction.support.TransactionSynchronizationManager.clear(); }
            await().atMost(Duration.ofSeconds(2)).untilAsserted(()->
                assertEquals(2,result.getResponse().getContentAsString().split("event:recheck",-1).length-1));
        }
    }
}
