package com.jovanne.smartApi.application.services;

import com.jovanne.smartApi.domain.exceptions.InvalidAudioException;
import com.jovanne.smartApi.domain.interfaces.IAudioTranscriptionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.audio.transcription.AudioTranscriptionOptions;
import org.springframework.ai.audio.transcription.AudioTranscriptionPrompt;
import org.springframework.ai.audio.transcription.AudioTranscriptionResponse;
import org.springframework.ai.audio.transcription.TranscriptionModel;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.content.Media;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.MimeType;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Service
public class AudioTranscriber implements IAudioTranscriptionService, TranscriptionModel {

    private static final Logger log = LoggerFactory.getLogger(AudioTranscriber.class);
    private static final String USER_INSTRUCTION = "Transcreva fielmente este áudio em português do Brasil.";

    private final ChatClient transcriptionChatClient;
    private final AudioMediaValidator audioMediaValidator;

    public AudioTranscriber(
            ChatClient.Builder chatClientBuilder,
            AudioMediaValidator audioMediaValidator,
            @Value("classpath:/prompts/transcription.st") Resource transcriptionSystemPrompt,
            @Value("${api.audio.transcription-model:gemini-2.5-flash}") String transcriptionModel
    ) throws IOException {
        this.audioMediaValidator = audioMediaValidator;
        var optionsBuilder = ChatOptions.builder()
                .model(transcriptionModel)
                .temperature(0.0);

        this.transcriptionChatClient = chatClientBuilder.clone()
                .defaultSystem(transcriptionSystemPrompt.getContentAsString(StandardCharsets.UTF_8))
                .defaultOptions(optionsBuilder)
                .build();
    }

    @Override
    public AudioTranscriptionResponse call(AudioTranscriptionPrompt audioTranscriptionPrompt) {
        throw new UnsupportedOperationException("Use transcribe(Resource, MimeType) para transcrição via Gemini.");
    }

    @Override
    public String transcribe(Resource audio) {
        return transcribe(audio, (MimeType) null);
    }

    @Override
    public String transcribe(Resource audio, @Nullable AudioTranscriptionOptions options) {
        return transcribe(audio, (MimeType) null);
    }

    @Override
    public String transcribe(Resource audio, @Nullable MimeType mimeType) {
        var validated = audioMediaValidator.validateAndRead(audio, mimeType);
        log.debug("Transcrevendo áudio via Gemini (mimeType={}, bytes={})",
                validated.mimeType(), validated.sizeBytes());

        try {
            var media = new Media(validated.mimeType(), validated.resource());
            String transcription = transcriptionChatClient.prompt()
                    .user(u -> u
                            .text(USER_INSTRUCTION)
                            .media(media))
                    .call()
                    .content();

            if (transcription == null || transcription.isBlank()) {
                throw new InvalidAudioException("Não foi possível identificar fala compreensível no áudio.");
            }

            return transcription.trim();
        } catch (InvalidAudioException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Falha ao transcrever áudio via Google Gemini: {}", ex.getMessage());
            throw new RuntimeException("Erro ao transcrever áudio via Google Gemini.", ex);
        }
    }
}
