package com.jovanne.smartApi.infraestructure.http.handlers;

import com.jovanne.smartApi.domain.exceptions.InvalidAudioException;
import com.jovanne.smartApi.domain.exceptions.apiExceptions.ApiClientException;
import com.jovanne.smartApi.infraestructure.http.response.internal.ErrorResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.List;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(InvalidAudioException.class)
    public ResponseEntity<ErrorResponse> handleInvalidAudio(InvalidAudioException ex) {
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(new ErrorResponse(
                        HttpStatus.BAD_REQUEST.value(),
                        "Arquivo de áudio inválido",
                        List.of(ex.getMessage())
                ));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleMaxUploadSize(MaxUploadSizeExceededException ex) {
        return ResponseEntity
                .status(HttpStatus.CONTENT_TOO_LARGE)
                .body(new ErrorResponse(
                        HttpStatus.CONTENT_TOO_LARGE.value(),
                        "Arquivo de áudio excede o tamanho máximo permitido (10 MB)",
                        List.of("Envie um arquivo de áudio com no máximo 10 MB.")
                ));
    }

    @ExceptionHandler(ApiClientException.class)
    public ResponseEntity<ErrorResponse> handleApiClientError(ApiClientException ex){
        return ResponseEntity
                .status(ex.getStatusCode())
                .body(ErrorResponse.fromApiException(ex));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleAnyException(Exception ex){
        var errorMessage = ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage();
        var body = new ErrorResponse(
                500,
                "Erro interno no servidor",
                List.of(errorMessage != null ? errorMessage : "")
        );

        // apenas para depurar momentaneamente
        ex.printStackTrace();
        return ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(body);
    }


}
