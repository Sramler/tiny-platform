package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.identityaccess.application.port.NativeIdentityCommands;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BuiltinUserProtectionTest {
    private NativeIdentityCommands.Definition definition(String username, boolean enabled) {
        return new NativeIdentityCommands.Definition(username,"stable-code",enabled,true,true,true);
    }
    @Test void builtinProtectionUsesFlagInsteadOfUsername() {
        var before=new NativeIdentityCommands.GlobalView("42","1",definition("any-initial-account",true),true);
        assertThrows(RuntimeException.class,()->JdbcNativeGlobalIdentities.requireMutableUsername(before,definition("renamed",true)));
    }
    @Test void ordinaryAccountWithAdministratorNameCanBeRenamedAfterAuthorization() {
        var before=new NativeIdentityCommands.GlobalView("43","1",definition("platform_admin",true),false);
        assertDoesNotThrow(()->JdbcNativeGlobalIdentities.requireMutableUsername(before,definition("renamed",true)));
    }
    @Test void builtinFlagDoesNotPreventSecurityContainment() {
        var before=new NativeIdentityCommands.GlobalView("42","1",definition("initial",true),true);
        assertDoesNotThrow(()->JdbcNativeGlobalIdentities.requireMutableUsername(before,definition("initial",false)));
    }
}
