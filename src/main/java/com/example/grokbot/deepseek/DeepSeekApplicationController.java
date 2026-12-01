package com.example.grokbot.deepseek;

import com.example.grokbot.deepseek.DeepSeekAppModels.AsrResponse;
import com.example.grokbot.deepseek.DeepSeekAppModels.FetchRequest;
import com.example.grokbot.deepseek.DeepSeekAppModels.FetchResponse;
import com.example.grokbot.deepseek.DeepSeekAppModels.FileInfo;
import com.example.grokbot.deepseek.DeepSeekAppModels.OcrResponse;
import com.example.grokbot.deepseek.DeepSeekAppModels.SafetyCheckRequest;
import com.example.grokbot.deepseek.DeepSeekAppModels.SafetyResult;
import com.example.grokbot.deepseek.DeepSeekAppModels.SearchRequest;
import com.example.grokbot.deepseek.DeepSeekAppModels.SearchResponse;
import com.example.grokbot.deepseek.DeepSeekAppModels.Status;
import com.example.grokbot.deepseek.DeepSeekAppModels.TtsRequest;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** DeepSeek application API gateway used by the capability center. */
@RestController
@RequestMapping("/v1/deepseek")
public class DeepSeekApplicationController {

    private final DeepSeekApplicationClient client;

    public DeepSeekApplicationController(DeepSeekApplicationClient client) {
        this.client = client;
    }

    @GetMapping("/status")
    public Mono<Status> status() {
        return Mono.just(client.status());
    }

    @PostMapping("/search")
    public Mono<SearchResponse> search(@RequestBody SearchRequest request) {
        return client.search(request);
    }

    @PostMapping("/fetch")
    public Mono<FetchResponse> fetch(@RequestBody FetchRequest request) {
        return client.fetch(request);
    }

    @PostMapping("/safety/check")
    public Mono<SafetyResult> safety(@RequestBody SafetyCheckRequest request) {
        return client.safetyCheck(request == null ? null : request.text());
    }

    @PostMapping(value = "/asr", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<AsrResponse> asr(@RequestPart("file") FilePart file) {
        return read(file).flatMap(bytes -> client.transcribe(file.filename(), bytes));
    }

    @PostMapping(value = "/tts", produces = {MediaType.APPLICATION_OCTET_STREAM_VALUE,
            "audio/wav", "audio/L16"})
    public Mono<ResponseEntity<byte[]>> tts(@RequestBody TtsRequest request) {
        String format = request == null || request.format() == null ? "wav" : request.format();
        return client.synthesize(request)
                .map(audio -> ResponseEntity.ok()
                        .contentType("wav".equalsIgnoreCase(format)
                                ? MediaType.parseMediaType("audio/wav")
                                : MediaType.APPLICATION_OCTET_STREAM)
                        .header(HttpHeaders.CONTENT_DISPOSITION,
                                "inline; filename=\"speech." + format + "\"")
                        .body(audio));
    }

    @PostMapping(value = "/ocr", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<OcrResponse> ocr(@RequestPart("file") FilePart file,
            @RequestPart(name = "purpose", required = false) String purpose) {
        return read(file).flatMap(bytes -> client.ocr(file.filename(), bytes,
                purpose == null ? "text_recognition" : purpose));
    }

    @PostMapping(value = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<FileInfo> upload(@RequestPart("file") FilePart file,
            @RequestPart(name = "purpose", required = false) String purpose) {
        return read(file).flatMap(bytes -> client.uploadFile(file.filename(), bytes,
                purpose == null ? "user_data" : purpose));
    }

    private Mono<byte[]> read(FilePart file) {
        return DataBufferUtils.join(file.content())
                .map(buffer -> {
                    byte[] bytes = new byte[buffer.readableByteCount()];
                    buffer.read(bytes);
                    DataBufferUtils.release(buffer);
                    return bytes;
                });
    }
}
