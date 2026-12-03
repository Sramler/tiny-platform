package com.tiny.platform.infrastructure.auth.user.service;

import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import com.tiny.platform.infrastructure.auth.user.domain.UserAuthCredential;
import com.tiny.platform.infrastructure.auth.user.domain.UserAuthScopePolicy;
import com.tiny.platform.infrastructure.auth.user.domain.UserAuthenticationMethod;
import com.tiny.platform.infrastructure.auth.user.repository.UserAuthScopePolicyRepository;
import com.tiny.platform.infrastructure.auth.user.support.UserAuthenticationMethodProfile;
import com.tiny.platform.infrastructure.auth.user.support.UserAuthenticationMethodProfiles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 认证方式运行时读取服务。
 *
 * <p>PASSWORD/TOTP 直接读取账号的 LOCAL/GLOBAL 材料，不依赖作用域方法策略。
 * 其他认证方式只读取当前激活作用域的显式策略，不做跨作用域回退。</p>
 */
@Service
public class UserAuthenticationMethodProfileService {

    private final UserAuthScopePolicyRepository scopePolicyRepository;
    private final com.tiny.platform.infrastructure.auth.user.repository.UserAuthCredentialRepository credentialRepository;

    @Autowired
    public UserAuthenticationMethodProfileService(UserAuthScopePolicyRepository scopePolicyRepository,com.tiny.platform.infrastructure.auth.user.repository.UserAuthCredentialRepository credentialRepository) {
        this.scopePolicyRepository = java.util.Objects.requireNonNull(scopePolicyRepository);
        this.credentialRepository=java.util.Objects.requireNonNull(credentialRepository);
    }

    public List<UserAuthenticationMethodProfile> loadEnabledMethodProfiles(
            Long userId,
            String activeScopeType,
            Long activeTenantId) {
        String scopeKey = resolveScopeKey(activeScopeType, activeTenantId);
        return loadRowsFromNewModel(userId, scopeKey).stream()
                .map(UserAuthenticationMethodProfiles::from)
                .filter(UserAuthenticationMethodProfile::isMethodEnabled)
                .sorted(Comparator.comparingInt(UserAuthenticationMethodProfile::authenticationPriority))
                .toList();
    }

    public Optional<UserAuthenticationMethodProfile> findEffectiveMethodProfile(
            Long userId,
            String activeScopeType,
            Long activeTenantId,
            String authenticationProvider,
            String authenticationType) {
        String scopeKey = resolveScopeKey(activeScopeType, activeTenantId);
        return findRowFromNewModel(
                userId,
                scopeKey,
                authenticationProvider,
                authenticationType
        ).map(UserAuthenticationMethodProfiles::from);
    }

    public boolean existsEffectiveMethod(
            Long userId,
            String activeScopeType,
            Long activeTenantId,
            String authenticationProvider,
            String authenticationType) {
        return findEffectiveMethodProfile(
                userId,
                activeScopeType,
                activeTenantId,
                authenticationProvider,
                authenticationType
        ).isPresent();
    }

    private List<UserAuthenticationMethod> loadRowsFromNewModel(Long userId, String scopeKey) {
        if (userId == null || scopeKey == null) {
            return List.of();
        }
        return selectNativeRealmRows(userId,scopeKey).stream()
                .map(this::toStorageRecordFromNewModel)
                .toList();
    }

    private Optional<UserAuthenticationMethod> findRowFromNewModel(
            Long userId,
            String scopeKey,
            String authenticationProvider,
            String authenticationType) {
        if (userId == null
                || scopeKey == null
                || authenticationProvider == null
                || authenticationType == null) {
            return Optional.empty();
        }
        return selectNativeRealmRows(userId,scopeKey).stream()
                .filter(row->authenticationProvider.equals(row.getCredential().getAuthenticationProvider()))
                .filter(row->authenticationType.equals(row.getCredential().getAuthenticationType()))
                .findFirst().map(this::toStorageRecordFromNewModel);
    }

    /** Exact realm wins even if disabled; authentication never retries a GLOBAL password. */
    private List<UserAuthScopePolicy> selectNativeRealmRows(Long userId,String scopeKey) {
        var selected=new java.util.LinkedHashMap<String,UserAuthScopePolicy>();
        // Account TOTP has no per-scope enablement policy. This projection is never persisted.
        for(String accountMethod:List.of("PASSWORD","TOTP")) credentialRepository.findByUserIdAndAuthenticationProviderAndAuthenticationTypeAndRealmKey(userId,"LOCAL",accountMethod,"GLOBAL").ifPresent(credential->{
            var projection=new UserAuthScopePolicy();projection.setCredential(credential);projection.setCredentialId(credential.getId());
            projection.setScopeType(scopeKey.startsWith("TENANT:")?"TENANT":scopeKey);projection.setScopeKey(scopeKey);
            projection.setScopeId(scopeKey.startsWith("TENANT:")?Long.valueOf(scopeKey.substring(7)):null);
            projection.setIsMethodEnabled(true);projection.setIsPrimaryMethod("PASSWORD".equals(accountMethod));projection.setAuthenticationPriority("PASSWORD".equals(accountMethod)?0:1);
            selected.put("LOCAL:"+accountMethod,projection);
        });
        var exactMethods=new java.util.HashSet<String>();
        for(var credential:credentialRepository.selectNativeRealmRows(userId,scopeKey))
            if(scopeKey.equals(credential.getRealmKey()))exactMethods.add(credential.getAuthenticationProvider()+":"+credential.getAuthenticationType());
        for(var row:scopePolicyRepository.findByUserIdAndScopeKey(userId,scopeKey)) {
            var credential=row.getCredential();if("TOTP".equals(credential.getAuthenticationType())||"PASSWORD".equals(credential.getAuthenticationType()))continue;String realm=credential.getRealmKey();
            if(!"GLOBAL".equals(realm)&&!scopeKey.equals(realm))
                throw new IllegalStateException("Credential policy realm mismatch");
            if(credential.getCredentialGeneration()==null||credential.getCredentialGeneration()<=0)
                throw new IllegalStateException("Credential provenance missing");
            String key=credential.getAuthenticationProvider()+":"+credential.getAuthenticationType();
            if("GLOBAL".equals(realm)&&exactMethods.contains(key))continue;
            var previous=selected.get(key);
            if(previous==null){selected.put(key,row);continue;}
            boolean exact=scopeKey.equals(realm),oldExact=scopeKey.equals(previous.getCredential().getRealmKey());
            if(exact==oldExact)throw new IllegalStateException("Ambiguous credential realm policy");
            if(exact)selected.put(key,row);
        }
        return List.copyOf(selected.values());
    }

    private UserAuthenticationMethod toStorageRecordFromNewModel(UserAuthScopePolicy scopePolicy) {
        UserAuthCredential credential = scopePolicy.getCredential();
        UserAuthenticationMethod record = new UserAuthenticationMethod();
        record.setUserId(credential.getUserId());
        record.setCredentialId(credential.getId());
        record.setCredentialGeneration(credential.getCredentialGeneration());
        record.setCredentialRealm(new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Realm(
                com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.valueOf(credential.getRealmType()),credential.getRealmScopeId()));
        record.setTenantId(scopePolicy.getScopeId());
        record.setAuthenticationProvider(credential.getAuthenticationProvider());
        record.setAuthenticationType(credential.getAuthenticationType());
        record.setAuthenticationConfiguration(credential.getAuthenticationConfiguration());
        record.setLastVerifiedAt(credential.getLastVerifiedAt());
        record.setLastVerifiedIp(credential.getLastVerifiedIp());
        record.setExpiresAt(credential.getExpiresAt());
        record.setIsPrimaryMethod(scopePolicy.getIsPrimaryMethod());
        record.setIsMethodEnabled(scopePolicy.getIsMethodEnabled());
        record.setAuthenticationPriority(scopePolicy.getAuthenticationPriority());
        record.setRuntimeScopeType(scopePolicy.getScopeType());
        record.setRuntimeScopeKey(scopePolicy.getScopeKey());
        return record;
    }

    private String resolveScopeKey(String activeScopeType, Long activeTenantId) {
        if("PLATFORM".equals(activeScopeType)&&activeTenantId==null)return "PLATFORM";
        if("GLOBAL".equals(activeScopeType)&&activeTenantId==null)return "GLOBAL";
        if("TENANT".equals(activeScopeType)&&activeTenantId!=null&&activeTenantId>0)return "TENANT:"+activeTenantId;
        throw new IllegalArgumentException("Exact native credential policy scope required");
    }

    private boolean isPlatformScope(String activeScopeType) {
        if (activeScopeType == null || activeScopeType.isBlank()) {
            return false;
        }
        return TenantContextContract.SCOPE_TYPE_PLATFORM.equals(
                activeScopeType.trim().toUpperCase(Locale.ROOT)
        );
    }

    private boolean isGlobalScope(String activeScopeType) {
        if (activeScopeType == null || activeScopeType.isBlank()) {
            return false;
        }
        return "GLOBAL".equals(activeScopeType.trim().toUpperCase(Locale.ROOT));
    }

}
