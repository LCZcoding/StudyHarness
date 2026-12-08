package com.lcz.aiagentstudy.service;

import com.lcz.aiagentstudy.exception.BadRequestException;
import com.lcz.aiagentstudy.model.StudyDocument;
import com.lcz.aiagentstudy.model.TargetType;
import com.lcz.aiagentstudy.repository.AnnotationRepository;
import com.lcz.aiagentstudy.repository.KnowledgeItemRepository;
import com.lcz.aiagentstudy.repository.MessageRepository;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class BrowserDocumentVisionTest {
    private final UUID user = UUID.randomUUID();
    private final UUID id = UUID.randomUUID();
    private final AnnotationRepository annotations = mock(AnnotationRepository.class);
    private final StudyDocumentService documents = mock(StudyDocumentService.class);
    private final DeepSeekVisionClient vision = mock(DeepSeekVisionClient.class);
    private final AnnotationService service = new AnnotationService(annotations, mock(KnowledgeItemRepository.class),
            mock(MessageRepository.class), mock(AiCallRecorder.class), mock(ChatModel.class), documents, vision);

    @Test
    void usesTheSubmittedCropWithoutRenderingTheDocumentOnTheServer() throws IOException {
        var now = OffsetDateTime.now();
        when(documents.requireOwned(user, id)).thenReturn(new StudyDocument(id, "notes.pdf", StudyDocument.Format.PDF, 2, now));
        byte[] image = jpeg(26, 51);
        when(vision.ask(any(), any(), eq(image)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("回答")))));
        when(annotations.insertReturning(eq(user), any())).thenAnswer(call -> {
            AnnotationRepository.NewAnnotation request = call.getArgument(1);
            return new AnnotationRepository.AnnotationEntity(1, user, request.targetType(), request.targetId(),
                    request.parentId(), request.blockKey(), request.quote(), request.question(), request.answer(), false, now);
        });

        var result = service.ask(user, request("p-2-v-10-10-500-800"), image);

        assertThat(result.answer()).isEqualTo("回答");
        assertThat(result.quote()).isEqualTo("框选图像");
        assertThat(result.blockKey()).isEqualTo("p-2-v-10-10-500-800");
        verify(documents).requireOwned(user, id);
        verifyNoMoreInteractions(documents);
    }

    @Test
    void rejectsAnOversizedImageAndAnOutOfRangePageBeforeCallingTheModel() throws IOException {
        when(documents.requireOwned(user, id)).thenReturn(new StudyDocument(id, "notes.pdf", StudyDocument.Format.PDF,
                1, OffsetDateTime.now()));

        assertThatThrownBy(() -> service.ask(user, request("p-1-v"), jpeg(1501, 1)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("1500");
        assertThatThrownBy(() -> service.ask(user, request("p-2-v"), jpeg(1, 1)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("页码");
        verifyNoInteractions(vision);
    }

    private AnnotationService.AskRequest request(String anchor) {
        return new AnnotationService.AskRequest(TargetType.DOCUMENT, id.toString(), anchor, "图像", "是什么？", null);
    }

    private static byte[] jpeg(int width, int height) throws IOException {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "jpeg", bytes);
        return bytes.toByteArray();
    }
}
