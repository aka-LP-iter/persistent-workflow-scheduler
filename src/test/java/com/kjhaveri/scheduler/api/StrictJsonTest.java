package com.kjhaveri.scheduler.api;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// D-030, D-038 and D-048. Full context, because @WebMvcTest skips JacksonConfig.
@SpringBootTest
@AutoConfigureMockMvc
class StrictJsonTest {

    /** Valid on its own; each case makes one kind of change, in every step where the original text occurs. */
    private static final String VALID_BODY = """
            {"workflowName": "%s", "steps": [
              {"stepId": "a", "priority": 1, "maxAttempts": 2, "dependencies": []},
              {"stepId": "b", "priority": 1, "maxAttempts": 1, "dependencies": ["a"]}
            ]}
            """;

    @Autowired
    private MockMvc mockMvc;

    @ParameterizedTest(name = "T-28 {0} is MALFORMED_REQUEST and nothing is stored")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            priority as a string        | "priority": 1     | "priority": "10"
            priority as an empty string | "priority": 1     | "priority": ""
            priority as a blank string  | "priority": 1     | "priority": "  "
            priority as 1.5             | "priority": 1     | "priority": 1.5
            priority as 1.0             | "priority": 1     | "priority": 1.0
            priority out of int range   | "priority": 1     | "priority": 3000000000
            maxAttempts as a string     | "maxAttempts": 2  | "maxAttempts": "10"
            maxAttempts as a blank string | "maxAttempts": 2 | "maxAttempts": " "
            maxAttempts as 1.5          | "maxAttempts": 2  | "maxAttempts": 1.5
            stepId as a number          | "stepId": "a"     | "stepId": 123
            stepId as a decimal         | "stepId": "a"     | "stepId": 1.5
            stepId as a boolean         | "stepId": "a"     | "stepId": true
            dependency as a number      | ["a"]             | [123]
            unknown top-level field     | "steps":          | "owner": "x", "steps":
            misspelled dependencies     | "dependencies": []| "dependecies": []
            repeated dependencies       | "dependencies": ["a"] | "dependencies": ["a"], "dependencies": []
            repeated steps              | "steps":          | "steps": [], "steps":
            """)
    void rejectsBody(String description, String original, String replacement) throws Exception {
        String workflowName = "t28 " + description.replace(" ", "-");
        String validBody = VALID_BODY.formatted(workflowName);

        mockMvc.perform(post("/workflows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody.replace(original, replacement)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
                .andExpect(jsonPath("$.details").doesNotExist());
        mockMvc.perform(get("/workflows/{workflowName}", workflowName)).andExpect(status().isNotFound());

        // Guards the test itself: without the change, the same body is accepted.
        mockMvc.perform(post("/workflows").contentType(MediaType.APPLICATION_JSON).content(validBody))
                .andExpect(status().isCreated());
    }
}
