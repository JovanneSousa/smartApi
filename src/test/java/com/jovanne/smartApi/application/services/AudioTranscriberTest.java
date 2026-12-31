package com.jovanne.smartApi.application.services;

import com.jovanne.smartApi.domain.exceptions.InvalidAudioException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.util.MimeTypeUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AudioTranscriberTest {

    @Mock
    private ChatClient.Builder chatClientBuilder;

    @Mock
    private ChatClient.Builder clonedBuilder;

    @Mock
    private ChatClient chatClient;

    @Mock
    private ChatClient.ChatClientRequestSpec requestSpec;

    @Mock
    private ChatClient.CallResponseSpec callResponseSpec;

    private AudioTranscriber audioTranscriber;

    @BeforeEach
    void setUp() throws IOException {
        when(chatClientBuilder.clone()).thenReturn(clonedBuilder);
        when(clonedBuilder.defaultSystem(anyString())).thenReturn(clonedBuilder);
        when(clonedBuilder.defaultOptions(any(ChatOptions.Builder.class))).thenReturn(clonedBuilder);
        when(clonedBuilder.build()).thenReturn(chatClient);

        Resource promptResource = new ByteArrayResource("Transcreva em pt-BR.".getBytes(StandardCharsets.UTF_8));
        AudioMediaValidator validator = new AudioMediaValidator(AudioMediaValidator.DEFAULT_MAX_SIZE_BYTES);

        audioTranscriber = new AudioTranscriber(
                chatClientBuilder,
                validator,
                promptResource,
                "gemini-2.5-flash"
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldTranscribeValidAudioAndTrimResult() {
        when(chatClient.prompt()).thenReturn(requestSpec);
        when(requestSpec.user(any(Consumer.class))).thenReturn(requestSpec);
        when(requestSpec.call()).thenReturn(callResponseSpec);
        when(callResponseSpec.content()).thenReturn("  Gastei 80 reais no mercado ontem  \n");

        Resource audio = namedResource("recording-1.m4a", new byte[]{1, 2, 3, 4});

        String result = audioTranscriber.transcribe(audio, MimeTypeUtils.parseMimeType("audio/x-m4a"));

        assertThat(result).isEqualTo("Gastei 80 reais no mercado ontem");
        verify(chatClient).prompt();
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldSupportSingleArgTranscribeUsingExtensionFallback() {
        when(chatClient.prompt()).thenReturn(requestSpec);
        when(requestSpec.user(any(Consumer.class))).thenReturn(requestSpec);
        when(requestSpec.call()).thenReturn(callResponseSpec);
        when(callResponseSpec.content()).thenReturn("Paguei 40 reais de gasolina");

        Resource audio = namedResource("voice.ogg", new byte[]{5, 6, 7});

        String result = audioTranscriber.transcribe(audio);

        assertThat(result).isEqualTo("Paguei 40 reais de gasolina");
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldThrowInvalidAudioExceptionWhenGeminiReturnsBlank() {
        when(chatClient.prompt()).thenReturn(requestSpec);
        when(requestSpec.user(any(Consumer.class))).thenReturn(requestSpec);
        when(requestSpec.call()).thenReturn(callResponseSpec);
        when(callResponseSpec.content()).thenReturn("   ");

        Resource audio = namedResource("silent.ogg", new byte[]{1, 2, 3});

        assertThatThrownBy(() -> audioTranscriber.transcribe(audio, MimeTypeUtils.parseMimeType("audio/ogg")))
                .isInstanceOf(InvalidAudioException.class)
                .hasMessageContaining("fala compreensível");
    }

    @Test
    void shouldRejectInvalidAudioBeforeCallingGemini() {
        Resource invalid = namedResource("doc.pdf", new byte[]{1, 2, 3});

        assertThatThrownBy(() -> audioTranscriber.transcribe(invalid, MimeTypeUtils.parseMimeType("application/pdf")))
                .isInstanceOf(InvalidAudioException.class);
    }

    private static Resource namedResource(String filename, byte[] bytes) {
        return new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        };
    }
}
