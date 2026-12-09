package com.logss.main.traces;

import com.logss.main.traces.helpers.Attributes;
import io.opentelemetry.proto.trace.v1.Span;
import io.opentelemetry.proto.trace.v1.Status;

import java.util.HexFormat;
import java.util.Map;

public record SpanInfo(
        String traceId,
        String spanId,
        String parentSpanId,
        String name,
        String category,
        long startNs,
        long endNs,
        String status,
        String service,
        String instanceId,
        String codeFunction,
        String dbOperation,
        String dbTable,
        String sql,
        String httpMethod,
        String httpUrl,
        Integer httpStatus,
        String route,
        HttpBodies bodies           // request and response body, when the agent extension recorded them
) {

    private static final HexFormat HEX = HexFormat.of();

    static SpanInfo from(Span span, String service, String instanceId) {
        Map<String, Object> attributes = Attributes.toMap(span.getAttributesList());

        String httpMethod = Attributes.str(attributes, "http.request.method", "http.method");
        String sql = Attributes.str(attributes, "db.query.text", "db.statement");

        return new SpanInfo(
                HEX.formatHex(span.getTraceId().toByteArray()),
                HEX.formatHex(span.getSpanId().toByteArray()),
                span.getParentSpanId().isEmpty() ? null : HEX.formatHex(span.getParentSpanId().toByteArray()),
                span.getName(),
                category(span.getKind(), attributes, httpMethod),
                span.getStartTimeUnixNano(),
                span.getEndTimeUnixNano(),
                status(span.getStatus().getCode()),
                service,
                instanceId,
                codeFunction(attributes),
                Attributes.str(attributes, "db.operation.name", "db.operation"),
                Attributes.str(attributes, "db.collection.name", "db.sql.table"),
                sql == null || sql.isBlank() ? null : sql,
                httpMethod,
                Attributes.str(attributes, "url.full", "http.url", "url.path", "http.target"),
                Attributes.integer(attributes, "http.response.status_code", "http.status_code"),
                Attributes.str(attributes, "http.route"),
                HttpBodies.from(attributes)
        );
    }

    double durationMs() {
        return (endNs - startNs) / 1_000_000.0;
    }

    boolean isRoot() {
        return parentSpanId == null;
    }

    private static String category(Span.SpanKind kind, Map<String, Object> attributes, String httpMethod) {
        if (Attributes.str(attributes, "db.system.name", "db.system") != null) {
            return "db";
        }
        if (Attributes.str(attributes, "messaging.system") != null) {
            return "messaging";
        }
        if (httpMethod != null && kind == Span.SpanKind.SPAN_KIND_SERVER) {
            return "http_server";
        }
        if (httpMethod != null && kind == Span.SpanKind.SPAN_KIND_CLIENT) {
            return "http_client";
        }
        if (kind == Span.SpanKind.SPAN_KIND_INTERNAL) {
            return "code";
        }
        return "other";
    }

    private static String status(Status.StatusCode code) {
        return switch (code) {
            case STATUS_CODE_ERROR -> "error";
            case STATUS_CODE_OK -> "ok";
            default -> "unset";
        };
    }

    /** "OrderRepository.findAll", from either the new code.function.name or the older code.namespace + code.function. */
    private static String codeFunction(Map<String, Object> attributes) {

        String qualified = Attributes.str(attributes, "code.function.name");

        if (qualified != null) {
            int method = qualified.lastIndexOf('.');
            int type = method > 0 ? qualified.lastIndexOf('.', method - 1) : -1;
            return qualified.substring(type + 1);
        }

        String function = Attributes.str(attributes, "code.function");

        if (function == null) {
            return null;
        }

        String namespace = Attributes.str(attributes, "code.namespace");

        return namespace == null ? function : namespace.substring(namespace.lastIndexOf('.') + 1) + "." + function;
    }
}
