package com.upscaller.inference_worker.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test: both services must (de)serialise the golden files in /contracts identically,
 * so TaskMessage/ResultMessage cannot drift apart unnoticed (T-051). Same test exists in the other service.
 */
class MessageContractTest {

    private final ObjectMapper mapper = new ObjectMapper()
            .findAndRegisterModules()
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private void roundTrip(String file, Class<?> type) throws IOException {
        JsonNode golden = mapper.readTree(new File("../contracts/" + file));
        Object dto = mapper.treeToValue(golden, type);
        assertEquals(golden, mapper.readTree(mapper.writeValueAsString(dto)), file + " does not round-trip through " + type.getSimpleName());
    }

    @Test
    void taskMessageMatchesContract() throws IOException {
        roundTrip("task-message.json", TaskMessage.class);
    }

    @Test
    void resultMessageMatchesContract() throws IOException {
        roundTrip("result-message.json", ResultMessage.class);
    }

    @Test
    void unknownFieldsFromNewerPeersAreIgnored() throws IOException {
        TaskMessage m = mapper.readValue("{\"taskId\":\"123e4567-e89b-12d3-a456-426614174000\",\"future\":1}", TaskMessage.class);
        assertEquals(java.util.UUID.fromString("123e4567-e89b-12d3-a456-426614174000"), m.getTaskId());
    }

    @Test
    void oldMessagesWithoutRoutingFieldsStillParse() throws IOException {
        TaskMessage m = mapper.readValue(
                "{\"taskId\":\"123e4567-e89b-12d3-a456-426614174000\",\"scaleFactor\":4,\"originalFileKey\":\"k\"}",
                TaskMessage.class);
        assertEquals(4, m.getScaleFactor());
    }
}
