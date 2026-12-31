package com.jovanne.smartApi.infraestructure.telegram;

import com.jovanne.smartApi.application.dtos.CategoryDTO;
import com.jovanne.smartApi.application.dtos.LoginDTO;
import com.jovanne.smartApi.application.services.AudioMediaValidator;
import com.jovanne.smartApi.application.tool.ToolResultHolder;
import com.jovanne.smartApi.domain.entities.RennovationResult;
import com.jovanne.smartApi.domain.exceptions.InvalidAudioException;
import com.jovanne.smartApi.domain.interfaces.IAudioTranscriptionService;
import com.jovanne.smartApi.domain.interfaces.IAuthService;
import com.jovanne.smartApi.domain.interfaces.ITransactionService;
import com.jovanne.smartApi.infraestructure.data.TokenStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.methods.GetFile;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Component
public class TelegramMessageHandler {
    private static final Logger log = LoggerFactory.getLogger(TelegramMessageHandler.class);
    private static final MimeType DEFAULT_VOICE_MIME_TYPE = MimeTypeUtils.parseMimeType("audio/ogg");

    private final TelegramContext telegramContext;
    private final ToolResultHolder holderResult;
    private final ChatClient chatClient;
    private final IAudioTranscriptionService audioTranscriptionService;
    private final AudioMediaValidator audioMediaValidator;
    private final IAuthService authService;
    private final TokenStore tokenStore;
    private final ITransactionService transactionService;
    private final TelegramClient telegramClient;

    public TelegramMessageHandler(
            @Value("${telegram.bot.token}") String token,
            @Value("classpath:/prompts/system.st") Resource systemPrompt,
            ITransactionService transactionService,
            TelegramContext telegramContext,
            IAuthService authService,
            TokenStore tokenStore,
            ToolResultHolder holderResult,
            ChatClient.Builder builder,
            IAudioTranscriptionService audioTranscriptionService,
            AudioMediaValidator audioMediaValidator) throws IOException {
        this.telegramContext = telegramContext;
        this.authService = authService;
        this.tokenStore = tokenStore;
        this.holderResult = holderResult;
        this.audioTranscriptionService = audioTranscriptionService;
        this.audioMediaValidator = audioMediaValidator;
        this.transactionService = transactionService;
        this.telegramClient = new OkHttpTelegramClient(token);
        this.chatClient = builder.clone()
                .defaultTools(transactionService)
                .defaultSystem(systemPrompt.getContentAsString(StandardCharsets.UTF_8))
                .build();
    }

    public void handle(Message message) {
        var chatId = message.getChatId();

        telegramContext.setChatId(chatId);
        holderResult.clear();

        try {
            if(!authService.hasVinculedUser(chatId)) {
                handleFirstAccess(chatId, message.getText());
                return;
            }

            if(!tokenStore.hasToken(chatId)) {
                var refreshed = authService.refreshToken(chatId);
                if(refreshed == RennovationResult.LOGIN_REQUIRED) {
                    sendMessage(chatId, "Sua sessão expirou. Envie seu login:");
                    return;
                }
            }

            if(message.hasVoice()) {
                handleVoice(chatId, message);
            } else if (message.hasText()) {
                handleText(chatId, message.getText());
            }
        } finally {
            telegramContext.clear();
            holderResult.clear();
        }
    }

    private void handleFirstAccess(Long chatId, String text) {
        if (text != null && text.contains(":")) {
            var parts = text.split(":", 2);
            try {
                authService.executeLogin(new LoginDTO(
                        chatId, parts[0].trim(), parts[1].trim(), "fin"));

                sendMessage(chatId, "Login realizado! Pode começar a usar.");
            } catch (Exception ex) {
                sendMessage(chatId, "Login inválido. Tente: login:senha");
            }
        } else {
            sendMessage(chatId, "Bem vindo! Envie seu login no formato: login:senha");
        }
    }

    private void handleText(Long chatId, String userMessage) {
        try {
            var categories = CategoryDTO.formatSystemPrompt(
                    transactionService.listCategories());
            var currentDateTime = LocalDateTime.now().format(DateTimeFormatter.ISO_DATE_TIME);

            System.out.println("chamou categorias: " + categories);

            var result = chatClient.prompt()
                    .system(s -> s
                            .param("currentDateTime", currentDateTime)
                            .param("categories", categories))
                    .user(userMessage)
                    .call()
                    .content();

            var toolResult = holderResult.get();
            if (toolResult != null && !toolResult.success()) {
                sendMessage(chatId, "Erro " + toolResult.statusCode() + ": " + result);
            } else {
                sendMessage(chatId, result);
            }

        } catch (Exception ex) {
            Throwable t = ex;
            while (t != null) {
                System.out.println("Classe: " + t.getClass().getName());
                System.out.println("Mensagem: " + t.getMessage());
                t = t.getCause();
            }
            sendMessage(chatId, "Erro ao processar sua mensagem. Tente novamente.");
        }
    }

    private void handleVoice(Long chatId, Message message) {
        try {
            var voice = message.getVoice();
            audioMediaValidator.validateDeclaredSize(voice.getFileSize());

            var file = telegramClient.execute(GetFile.builder().fileId(voice.getFileId()).build());
            audioMediaValidator.validateDeclaredSize(file.getFileSize());

            byte[] audioBytes;
            long maxBytes = audioMediaValidator.getMaxSizeBytes();
            try (InputStream stream = telegramClient.downloadFileAsStream(file)) {
                audioBytes = stream.readNBytes((int) Math.min(maxBytes + 1, Integer.MAX_VALUE));
            }

            if (audioBytes.length > maxBytes) {
                throw new InvalidAudioException("Áudio muito grande. O limite máximo é de 10 MB.");
            }

            String filename = extractFileName(file.getFilePath(), "voice.ogg");
            Resource resource = new ByteArrayResource(audioBytes) {
                @Override
                public String getFilename() {
                    return filename;
                }
            };

            MimeType mimeType = parseMimeTypeOrDefault(voice.getMimeType(), DEFAULT_VOICE_MIME_TYPE);
            var userMessage = audioTranscriptionService.transcribe(resource, mimeType);

            handleText(chatId, userMessage);

        } catch (InvalidAudioException ex) {
            log.warn("Áudio inválido recebido no Telegram (chatId={}): {}", chatId, ex.getMessage());
            sendMessage(chatId, ex.getMessage());
        } catch (Exception ex) {
            log.error("Erro ao processar áudio no Telegram (chatId={}): {}", chatId, ex.getMessage());
            sendMessage(chatId, "Erro ao processar o áudio. Tente novamente.");
        }
    }

    private MimeType parseMimeTypeOrDefault(String rawMimeType, MimeType fallback) {
        if (rawMimeType == null || rawMimeType.isBlank()) {
            return fallback;
        }
        try {
            return MimeTypeUtils.parseMimeType(rawMimeType);
        } catch (IllegalArgumentException _) {
            return fallback;
        }
    }

    private String extractFileName(String filePath, String fallback) {
        if (filePath == null || filePath.isBlank()) {
            return fallback;
        }
        int lastSlash = filePath.lastIndexOf('/');
        return lastSlash >= 0 && lastSlash < filePath.length() - 1
                ? filePath.substring(lastSlash + 1)
                : filePath;
    }

    private void sendMessage(Long chatId, String text) {
        try {
            telegramClient.execute(SendMessage.builder()
                    .chatId(chatId)
                    .text(text)
                    .build());
        } catch (TelegramApiException e) {
            e.printStackTrace();
        }
    }
}
