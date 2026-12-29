package com.campushub;

import com.campushub.common.exception.AppException;
import com.campushub.modules.identity.repository.IdentityMediaRepository;
import com.campushub.modules.upload.service.UploadService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("test")
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:media;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
class IdentityUploadRollbackTest {
    @Autowired UploadService uploads;
    @Autowired IdentityMediaRepository images;
    @Autowired PlatformTransactionManager manager;

    private final MockMultipartFile image = new MockMultipartFile("file", "sample.jpg", "image/jpeg",
            new byte[]{-1,-40,-1,0,0,0,0,0,0,0,0,0});

    @Test
    void requiresTransactionBeforeWriting() {
        assertThrows(IllegalTransactionStateException.class, () -> uploads.uploadIdentityImage(image));
    }

    @Test
    void failedSelfieRollsBackCard() {
        long before = images.count();
        assertThrows(AppException.class, () -> new TransactionTemplate(manager).executeWithoutResult(status -> {
            uploads.uploadIdentityImage(image);
            images.flush();
            uploads.uploadIdentityImage(new MockMultipartFile("selfie", new byte[0]));
        }));
        assertEquals(before, images.count());
    }

    @Test
    void rollbackRemovesBothImagesAndPreservesEarlierCommit() throws Exception {
        var tx = new TransactionTemplate(manager);
        String url = tx.execute(status -> uploads.uploadIdentityImage(image));
        UUID key = UUID.fromString(url.substring(url.lastIndexOf('/') + 1));
        long before = images.count();
        tx.executeWithoutResult(status -> {
            uploads.uploadIdentityImage(image);
            uploads.uploadIdentityImage(image);
            assertEquals(before + 2, images.count());
            status.setRollbackOnly();
        });
        assertEquals(before, images.count());
        assertArrayEquals(image.getBytes(), images.findById(key).orElseThrow().getPayload());
    }
}
