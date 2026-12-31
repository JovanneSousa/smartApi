package com.jovanne.smartApi.application.services;

import com.jovanne.smartApi.domain.exceptions.InvalidAudioException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.util.MimeTypeUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AudioMediaValidatorTest {

    private AudioMediaValidator validator;

    @BeforeEach
    void setUp() {
        validator = new AudioMediaValidator(1024); // 1 KB para testes rápidos
    }

    @ParameterizedTest
    @CsvSource({
            "audio/ogg, audio/ogg",
            "application/ogg, audio/ogg",
            "audio/opus, audio/ogg",
            "audio/mp4, audio/mp4",
            "audio/m4a, audio/mp4",
            "audio/x-m4a, audio/mp4",
            "audio/mpeg, audio/mpeg",
            "audio/mp3, audio/mpeg",
            "audio/wav, audio/wav",
            "audio/x-wav, audio/wav",
            "audio/aac, audio/aac",
            "audio/flac, audio/flac"
    })
    void shouldNormalizeSupportedMimeTypes(String inputMime, String expectedMime) {
        Resource resource = namedResource("sample.bin", new byte[]{1, 2, 3});

        var result = validator.validateAndRead(resource, MimeTypeUtils.parseMimeType(inputMime));

        assertThat(result.mimeType().toString()).isEqualTo(expectedMime);
        assertThat(result.sizeBytes()).isEqualTo(3);
    }

    @ParameterizedTest
    @CsvSource({
            "voice.ogg, audio/ogg",
            "recording-1.m4a, audio/mp4",
            "clip.mp3, audio/mpeg",
            "audio.wav, audio/wav",
            "note.aac, audio/aac",
            "track.flac, audio/flac"
    })
    void shouldFallbackToFilenameExtensionWhenMimeTypeIsNullOrOctetStream(String filename, String expectedMime) {
        Resource resource = namedResource(filename, new byte[]{10, 20, 30, 40});

        var fromNull = validator.validateAndRead(resource, null);
        var fromOctetStream = validator.validateAndRead(resource, MimeTypeUtils.APPLICATION_OCTET_STREAM);

        assertThat(fromNull.mimeType().toString()).isEqualTo(expectedMime);
        assertThat(fromOctetStream.mimeType().toString()).isEqualTo(expectedMime);
    }

    @Test
    void shouldRejectNullResource() {
        assertThatThrownBy(() -> validator.validateAndRead(null, MimeTypeUtils.parseMimeType("audio/ogg")))
                .isInstanceOf(InvalidAudioException.class)
                .hasMessageContaining("não informado");
    }

    @Test
    void shouldRejectEmptyAudio() {
        Resource empty = namedResource("voice.ogg", new byte[0]);

        assertThatThrownBy(() -> validator.validateAndRead(empty, MimeTypeUtils.parseMimeType("audio/ogg")))
                .isInstanceOf(InvalidAudioException.class)
                .hasMessageContaining("vazio");
    }

    @Test
    void shouldRejectAudioExceedingMaxSize() {
        Resource oversized = namedResource("voice.ogg", new byte[1025]);

        assertThatThrownBy(() -> validator.validateAndRead(oversized, MimeTypeUtils.parseMimeType("audio/ogg")))
                .isInstanceOf(InvalidAudioException.class)
                .hasMessageContaining("limite máximo");
    }

    @Test
    void shouldRejectDeclaredSizeExceedingLimit() {
        assertThatThrownBy(() -> validator.validateDeclaredSize(2048L))
                .isInstanceOf(InvalidAudioException.class)
                .hasMessageContaining("limite máximo");
    }

    @Test
    void shouldRejectUnsupportedMimeType() {
        Resource pdf = namedResource("doc.pdf", new byte[]{1, 2, 3});

        assertThatThrownBy(() -> validator.validateAndRead(pdf, MimeTypeUtils.parseMimeType("application/pdf")))
                .isInstanceOf(InvalidAudioException.class)
                .hasMessageContaining("não suportado");
    }

    @Test
    void shouldRejectUnknownExtensionWhenMimeTypeMissing() {
        Resource unknown = namedResource("file.txt", new byte[]{1, 2, 3});

        assertThatThrownBy(() -> validator.validateAndRead(unknown, null))
                .isInstanceOf(InvalidAudioException.class)
                .hasMessageContaining("Não foi possível identificar");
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
