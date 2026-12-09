package com.logss.main.traces;

import com.logss.main.traces.helpers.Attributes;

import java.util.Map;

/**
 * The request and response bodies of an incoming HTTP request, as recorded by the logss agent extension
 * (agent-extension/) on the server span. Null when the span carries none.
 */
public record HttpBodies(
        String requestBody,
        String requestContentType,
        Long requestSize,           // bytes the app read; may be more than requestBody holds
        boolean requestTruncated,
        String responseBody,
        String responseContentType,
        Long responseSize,
        boolean responseTruncated
) {

    static HttpBodies from(Map<String, Object> attributes) {
        Long requestSize = Attributes.lng(attributes, "http.request.body.size");
        Long responseSize = Attributes.lng(attributes, "http.response.body.size");
        String requestBody = Attributes.str(attributes, "logss.http.request.body");
        String responseBody = Attributes.str(attributes, "logss.http.response.body");

        if (requestBody == null && responseBody == null && requestSize == null && responseSize == null) {
            return null;
        }

        return new HttpBodies(
                requestBody,
                Attributes.str(attributes, "logss.http.request.content_type"),
                requestSize,
                Attributes.bool(attributes, "logss.http.request.body.truncated"),
                responseBody,
                Attributes.str(attributes, "logss.http.response.content_type"),
                responseSize,
                Attributes.bool(attributes, "logss.http.response.body.truncated"));
    }
}
