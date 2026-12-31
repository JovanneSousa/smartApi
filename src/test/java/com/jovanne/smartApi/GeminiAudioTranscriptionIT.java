package com.jovanne.smartApi;

import com.jovanne.smartApi.domain.interfaces.IAudioTranscriptionService;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.MimeTypeUtils;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "GENAI_KEY", matches = ".+")
class GeminiAudioTranscriptionIT {

    @Autowired
    IAudioTranscriptionService audioTranscriptionService;

    @ParameterizedTest
    @CsvSource({
            "recording-1.m4a, 80",
            "recording-2.m4a, 40",
            "recording-3.m4a, 120",
            "recording-4.m4a, 90",
            "recording-5.m4a, 200",
            "recording-6.m4a, 60",
    })
    void should_containExpectedKeywords_when_audioFilesAreProcessedByGemini(String fileName, String expectedKeyword) {
        var resource = new ClassPathResource("audio/" + fileName);

        var result = audioTranscriptionService.transcribe(resource, MimeTypeUtils.parseMimeType("audio/mp4"));

        assertThat(result).containsIgnoringCase(expectedKeyword);
    }
}
