package com.tiny.platform.application.controller.user;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
/** Legacy idempotency headers never reactivate retired non-native identity commands. */
class UserControllerIdempotencyIntegrationTest{
 @Test void duplicateLegacyKeyCannotRestoreCreateRoute()throws Exception{
  var mvc=RetiredIdentityControllerFixture.mvc();for(int attempt=0;attempt<2;attempt++)mvc.perform(post("/sys/users").header("X-Idempotency-Key","same-legacy-key").contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"legacy\"}")).andExpect(status().isNotFound());
 }
 @Test void changingTenantHeaderCannotRestoreLegacySharedWriter()throws Exception{
  var mvc=RetiredIdentityControllerFixture.mvc();for(String tenant:new String[]{"3","4"})mvc.perform(put("/sys/users/7").header("X-Active-Tenant-Id",tenant).header("X-Idempotency-Key","same-legacy-key").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}")).andExpect(status().isMethodNotAllowed());
 }
}
