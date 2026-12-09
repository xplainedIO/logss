package com.logss.main.traces;

import com.google.protobuf.InvalidProtocolBufferException;
import com.logss.main.traces.helpers.Attributes;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.trace.v1.ResourceSpans;
import io.opentelemetry.proto.trace.v1.ScopeSpans;
import io.opentelemetry.proto.trace.v1.Span;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/v1/traces")
public class TraceController {

    private final TraceService traceService;

    public TraceController(TraceService traceService, TracePrinter tracePrinter) {
        this.traceService = traceService;
    }

    @PostMapping(consumes = "application/x-protobuf", produces = "application/x-protobuf")
    public ResponseEntity<byte[]> exportTraces(@RequestBody byte[] body, @RequestHeader(value = "Content-Encoding", required = false) String encoding) {
        return traceService.exportTraces(body, encoding);
    }
}
