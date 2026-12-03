package com.tiny.platform.application.controller.user;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
/** Old coarse roles cannot restore a removed shared identity writer. Native PBAC routes have separate real-chain tests. */
class UserControllerRbacIntegrationTest{
 @AfterEach void clear(){SecurityContextHolder.clearContext();}
 @Test void coarseAdministratorRoleCannotRestoreLegacyCreate()throws Exception{
  SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("old-admin",null,AuthorityUtils.createAuthorityList("ROLE_ADMIN","system:user:create")));
  RetiredIdentityControllerFixture.mvc().perform(post("/sys/users").contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"legacy\",\"password\":\"not-a-real-password\"}")).andExpect(status().isNotFound());
 }
 @Test void coarseAdministratorRoleCannotRestoreLegacySharedUpdate()throws Exception{
  SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("old-admin",null,AuthorityUtils.createAuthorityList("ROLE_ADMIN","system:user:update")));
  RetiredIdentityControllerFixture.mvc().perform(put("/sys/users/7").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}")).andExpect(status().isMethodNotAllowed());
 }
}
