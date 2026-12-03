package com.tiny.platform.core.oauth.security;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.server.authorization.client.*;
import org.springframework.security.oauth2.server.authorization.settings.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
class NativeRegisteredClientRepositoryTest {
 private static RegisteredClient client(boolean user,boolean service,OAuth2TokenFormat format){var c=RegisteredClient.withId("owned-format-client").clientId("owned-format-client").clientAuthenticationMethod(ClientAuthenticationMethod.NONE).tokenSettings(TokenSettings.builder().accessTokenFormat(format).build());if(user)c.authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri("https://owned.example/callback");if(service)c.authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS);return c.build();}
 @Test void userOpaqueSaveFailsBeforePersist(){var delegate=mock(RegisteredClientRepository.class);var repo=new NativeRegisteredClientRepository(delegate);assertThatThrownBy(()->repo.save(client(true,false,OAuth2TokenFormat.REFERENCE))).isInstanceOf(IllegalStateException.class);verifyNoInteractions(delegate);}
 @Test void mixedGrantClientCannotHideUserOpaqueBehindServiceGrant(){var delegate=mock(RegisteredClientRepository.class);var repo=new NativeRegisteredClientRepository(delegate);assertThatThrownBy(()->repo.save(client(true,true,OAuth2TokenFormat.REFERENCE))).isInstanceOf(IllegalStateException.class);verifyNoInteractions(delegate);}
 @Test void persistedUserOpaqueIsRejectedOnBothLookups(){var delegate=mock(RegisteredClientRepository.class);var legacy=client(true,false,OAuth2TokenFormat.REFERENCE);when(delegate.findById(legacy.getId())).thenReturn(legacy);when(delegate.findByClientId(legacy.getClientId())).thenReturn(legacy);var repo=new NativeRegisteredClientRepository(delegate);assertThatThrownBy(()->repo.findById(legacy.getId())).isInstanceOf(IllegalStateException.class);assertThatThrownBy(()->repo.findByClientId(legacy.getClientId())).isInstanceOf(IllegalStateException.class);}
 @Test void signedUserConfigurationIsPassedUnchanged(){var delegate=mock(RegisteredClientRepository.class);var actual=client(true,false,OAuth2TokenFormat.SELF_CONTAINED);new NativeRegisteredClientRepository(delegate).save(actual);verify(delegate).save(same(actual));assertThat(actual.getTokenSettings().getAccessTokenTimeToLive()).isEqualTo(java.time.Duration.ofMinutes(5));}
 @Test void serviceOnlyReferenceRemainsIndependent(){var delegate=mock(RegisteredClientRepository.class);var actual=client(false,true,OAuth2TokenFormat.REFERENCE);new NativeRegisteredClientRepository(delegate).save(actual);verify(delegate).save(same(actual));}
}
