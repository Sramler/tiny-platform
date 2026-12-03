package com.tiny.platform.core.oauth.security;
import java.util.Objects;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.server.authorization.client.*;
import org.springframework.security.oauth2.server.authorization.settings.OAuth2TokenFormat;
/** User grants have one signed original-proof transport. Service-only clients retain their separate transport contract. */
public final class NativeRegisteredClientRepository implements RegisteredClientRepository {
 private final RegisteredClientRepository delegate;
 public NativeRegisteredClientRepository(RegisteredClientRepository delegate){this.delegate=Objects.requireNonNull(delegate);}
 @Override public void save(RegisteredClient client){requireUserFormat(client);delegate.save(client);}
 @Override public RegisteredClient findById(String id){return requireUserFormat(delegate.findById(id));}
 @Override public RegisteredClient findByClientId(String id){return requireUserFormat(delegate.findByClientId(id));}
 public static RegisteredClient requireUserFormat(RegisteredClient client){if(client==null)return null;var types=client.getAuthorizationGrantTypes();if(types.isEmpty())throw new IllegalStateException("Explicit OAuth client grant types required");boolean serviceOnly=types.size()==1&&types.contains(AuthorizationGrantType.CLIENT_CREDENTIALS);if(!serviceOnly&&!OAuth2TokenFormat.SELF_CONTAINED.equals(client.getTokenSettings().getAccessTokenFormat()))throw new IllegalStateException("Native user authorization requires SELF_CONTAINED signed original-proof access tokens");return client;}
}
