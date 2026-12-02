package com.intelligence.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

@Component
public class LlmOutputValidator {
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Schema schema;

    public LlmOutputValidator() {
        try (InputStream schemaStream = new ClassPathResource(
                "analysis/llm-output-schema-v1.0.json").getInputStream()) {
            this.schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                    .getSchema(schemaStream);
        } catch (IOException e) {
            throw new IllegalStateException("Unable to load LLM output schema v1.0", e);
        }
    }

    public void validate(String jsonOutput) throws ValidationException {
        if (jsonOutput == null) {
            throw new ValidationException("Output must be valid JSON");
        }
        final JsonNode output;
        try {
            output = objectMapper.readTree(jsonOutput);
        } catch (IOException e) {
            throw new ValidationException("Output is not valid JSON", e);
        }
        if (output == null) {
            throw new ValidationException("Output must contain a JSON value");
        }

        List<Error> errors = schema.validate(output);
        if (!errors.isEmpty()) {
            String details = errors.stream()
                    .map(Error::getMessage)
                    .sorted(Comparator.naturalOrder())
                    .collect(Collectors.joining("; "));
            throw new ValidationException("Output does not match schema v1.0: " + details);
        }
    }

    public static class ValidationException extends RuntimeException {
        public ValidationException(String message) { super(message); }
        public ValidationException(String message, Throwable cause) { super(message, cause); }
    }
}
