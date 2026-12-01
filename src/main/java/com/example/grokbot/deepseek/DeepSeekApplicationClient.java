package com.example.grokbot.deepseek;

import com.example.grokbot.deepseek.DeepSeekAppModels.*;
import reactor.core.publisher.Mono;

/** Port of the DeepSeek application APIs (search, fetch, files, OCR, ASR, TTS, safety). */
public interface DeepSeekApplicationClient {

    Status status();

    Mono<SearchResponse> search(SearchRequest request);

    Mono<FetchResponse> fetch(FetchRequest request);

    Mono<AsrResponse> transcribe(String fileName, byte[] audio);

    Mono<byte[]> synthesize(TtsRequest request);

    Mono<OcrResponse> ocr(String fileName, byte[] content, String purpose);

    Mono<FileInfo> uploadFile(String fileName, byte[] content, String purpose);

    Mono<SafetyResult> safetyCheck(String text);
}
