package com.tiny.platform.infrastructure.scheduling.pbac;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import static org.assertj.core.api.Assertions.*;
class SchedulingChainViewportCommandTest {
    private final ObjectMapper json=new ObjectMapper();
    private ObjectNode command(){return (ObjectNode)json.readTree("{\"commandId\":\"00000000-0000-4000-8000-000000000001\",\"expectedVersionRevision\":\"9007199254740993\",\"expectedViewportRevision\":\"0\",\"viewport\":{\"x\":1,\"y\":2,\"scale\":0.8}}");}
    @Test void losslessVersionAndCanonicalViewport(){var value=SchedulingChainViewportCommand.parse(command(),json);assertThat(value.expectedVersionRevision()).isEqualTo("9007199254740993");assertThat(value.viewport()).isEqualTo("{\"scale\":0.8,\"x\":1.0,\"y\":2.0}");}
    @Test void ownIdentityIsNeverInput(){for(String key:new String[]{"ownerId","userId","actorId","tenantId","status","definition"}){var input=command();input.put(key,"7");assertThatThrownBy(()->SchedulingChainViewportCommand.parse(input,json)).isInstanceOf(IllegalArgumentException.class);}}
    @Test void clearingHasExplicitNullAndStillRequiresRevision(){var input=command();input.putNull("viewport");assertThat(SchedulingChainViewportCommand.parse(input,json).viewport()).isNull();input.remove("expectedViewportRevision");assertThatThrownBy(()->SchedulingChainViewportCommand.parse(input,json)).isInstanceOf(IllegalArgumentException.class);}
    @Test void boundsAndTypesDoNotCoerceInvalidValues(){for(String invalid:new String[]{"{\"x\":0,\"y\":0,\"scale\":0}","{\"x\":0,\"y\":0,\"scale\":11}","{\"x\":10000001,\"y\":0,\"scale\":1}","{\"x\":\"0\",\"y\":0,\"scale\":1}"}){var input=command();input.set("viewport",json.readTree(invalid));assertThatThrownBy(()->SchedulingChainViewportCommand.parse(input,json)).isInstanceOf(IllegalArgumentException.class);}}
}
