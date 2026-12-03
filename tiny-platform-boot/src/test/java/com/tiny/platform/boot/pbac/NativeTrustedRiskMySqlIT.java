package com.tiny.platform.boot.pbac;
import org.junit.jupiter.api.Test;
/** Actual original credential SQL acceptance plus explicit component contract; full App/cluster evidence remains separate. */
class NativeTrustedRiskMySqlIT {
 @Test void currentOriginalCredentialRiskAndPointQueryOwnedSql()throws Exception{com.tiny.platform.identityaccess.infrastructure.jpa.pbac.NativeTrustedRiskOwnedProbe.main(new String[0]);}
 @Test void optionalRecencyAndClientSpoofContract(){com.tiny.platform.accesscontrol.application.pbac.TrustedRiskPipContractProbe.main(new String[0]);}
}
