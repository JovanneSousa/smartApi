package com.jovanne.smartApi.domain.interfaces;

import org.springframework.core.io.Resource;
import org.springframework.util.MimeType;

public interface IAudioTranscriptionService {

    String transcribe(Resource audio, MimeType mimeType);

    String transcribe(Resource audio);
}
