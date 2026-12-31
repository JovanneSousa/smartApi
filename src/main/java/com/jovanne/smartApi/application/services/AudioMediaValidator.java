package com.jovanne.smartApi.application.services;

import com.jovanne.smartApi.domain.exceptions.InvalidAudioException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Map;

@Component
public class AudioMediaValidator {

    public static final long DEFAULT_MAX_SIZE_BYTES = 10L * 1024 * 1024; // 10 MB

    private static final Map<String, String> NORMALIZED_MIME_TYPES = Map.ofEntries(
            Map.entry("audio/ogg", "audio/ogg"),
            Map.entry("application/ogg", "audio/ogg"),
            Map.entry("audio/opus", "audio/ogg"),
            Map.entry("audio/mp4", "audio/mp4"),
            Map.entry("audio/m4a", "audio/mp4"),
            Map.entry("audio/x-m4a", "audio/mp4"),
            Map.entry("audio/mpeg", "audio/mpeg"),
            Map.entry("audio/mp3", "audio/mpeg"),
            Map.entry("audio/wav", "audio/wav"),
            Map.entry("audio/x-wav", "audio/wav"),
            Map.entry("audio/wave", "audio/wav"),
            Map.entry("audio/aac", "audio/aac"),
            Map.entry("audio/flac", "audio/flac"),
            Map.entry("audio/x-flac", "audio/flac")
    );

    private static final Map<String, String> EXTENSION_TO_MIME = Map.of(
            "ogg", "audio/ogg",
            "oga", "audio/ogg",
            "opus", "audio/ogg",
            "m4a", "audio/mp4",
            "mp4", "audio/mp4",
            "mp3", "audio/mpeg",
            "wav", "audio/wav",
            "aac", "audio/aac",
            "flac", "audio/flac"
    );

    private final long maxSizeBytes;

    public AudioMediaValidator(
            @Value("${api.audio.max-size-bytes:10485760}") long maxSizeBytes
    ) {
        this.maxSizeBytes = maxSizeBytes;
    }

    public ValidatedAudio validateAndRead(Resource audio, MimeType requestedMimeType) {
        if (audio == null) {
            throw new InvalidAudioException("Arquivo de áudio não informado.");
        }

        MimeType normalizedMimeType = resolveAndValidateMimeType(audio, requestedMimeType);
        byte[] bytes = readBytesWithLimit(audio);

        if (bytes.length == 0) {
            throw new InvalidAudioException("Arquivo de áudio está vazio.");
        }

        String filename = audio.getFilename() != null ? audio.getFilename() : "audio";
        Resource byteResource = new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        };

        return new ValidatedAudio(byteResource, normalizedMimeType, bytes.length);
    }

    public void validateDeclaredSize(Long declaredSizeBytes) {
        if (declaredSizeBytes != null && declaredSizeBytes > maxSizeBytes) {
            throw new InvalidAudioException(
                    "Arquivo de áudio excede o limite máximo permitido de " + formatMaxSizeMb() + " MB."
            );
        }
    }

    public MimeType resolveAndValidateMimeType(Resource audio, MimeType requestedMimeType) {
        if (requestedMimeType != null) {
            String baseType = (requestedMimeType.getType() + "/" + requestedMimeType.getSubtype())
                    .toLowerCase(Locale.ROOT);
            if (!"application/octet-stream".equals(baseType)) {
                String normalized = NORMALIZED_MIME_TYPES.get(baseType);
                if (normalized == null) {
                    throw new InvalidAudioException(
                            "Formato de áudio não suportado: " + baseType
                                    + ". Formatos aceitos: OGG, M4A/MP4, MP3, WAV, AAC e FLAC."
                    );
                }
                return MimeTypeUtils.parseMimeType(normalized);
            }
        }

        String filename = audio.getFilename();
        if (filename != null) {
            int lastDot = filename.lastIndexOf('.');
            if (lastDot >= 0 && lastDot < filename.length() - 1) {
                String ext = filename.substring(lastDot + 1).toLowerCase(Locale.ROOT);
                String normalized = EXTENSION_TO_MIME.get(ext);
                if (normalized != null) {
                    return MimeTypeUtils.parseMimeType(normalized);
                }
            }
        }

        throw new InvalidAudioException(
                "Não foi possível identificar um formato de áudio suportado. Formatos aceitos: OGG, M4A/MP4, MP3, WAV, AAC e FLAC."
        );
    }

    public long getMaxSizeBytes() {
        return maxSizeBytes;
    }

    private byte[] readBytesWithLimit(Resource audio) {
        try {
            long contentLength = safeContentLength(audio);
            if (contentLength > maxSizeBytes) {
                throw new InvalidAudioException(
                        "Arquivo de áudio excede o limite máximo permitido de " + formatMaxSizeMb() + " MB."
                );
            }

            try (InputStream is = audio.getInputStream()) {
                byte[] data = is.readNBytes((int) Math.min(maxSizeBytes + 1, Integer.MAX_VALUE));
                if (data.length > maxSizeBytes) {
                    throw new InvalidAudioException(
                            "Arquivo de áudio excede o limite máximo permitido de " + formatMaxSizeMb() + " MB."
                    );
                }
                return data;
            }
        } catch (InvalidAudioException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new InvalidAudioException("Falha ao ler o arquivo de áudio enviado.", ex);
        }
    }

    private long safeContentLength(Resource audio) {
        try {
            return audio.contentLength();
        } catch (IOException | UnsupportedOperationException _) {
            return -1L;
        }
    }

    private long formatMaxSizeMb() {
        return Math.max(1L, maxSizeBytes / (1024L * 1024L));
    }

    public record ValidatedAudio(Resource resource, MimeType mimeType, int sizeBytes) {
    }
}
