package com.auramart.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import com.auramart.catalog.config.ImageProperties;
import com.auramart.catalog.domain.Product;
import com.auramart.catalog.dto.ProductResponse;
import com.auramart.catalog.image.FakeImageStorage;
import com.auramart.catalog.mapper.ProductMapper;
import com.auramart.catalog.repository.ProductRepository;
import com.auramart.common.error.BusinessException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;

/** The upload order and the clean-up rules, with an in-memory bucket and a fake transaction manager. */
@ExtendWith(MockitoExtension.class)
class ProductImageServiceTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};

    @Mock
    private ProductRepository repository;

    @Mock
    private PlatformTransactionManager transactionManager;

    private final FakeImageStorage storage = new FakeImageStorage();
    private ProductImageService service;
    private Product product;

    @BeforeEach
    void setUp() {
        ImageProperties props = new ImageProperties("bucket", "", "us-east-1", true, "", "",
                Duration.ofMinutes(60), DataSize.ofMegabytes(5), false);
        service = new ProductImageService(repository, new ProductMapper(storage), storage,
                new TransactionTemplate(transactionManager), props);
        product = new Product();
        product.setId(UUID.randomUUID());
        product.setSku("IMG-1");
        product.setName("Lamp");
        product.setDescription("A lamp");
        product.setCategory("home");
        product.setPrice(new BigDecimal("10.00"));
        product.setCurrency("INR");
        product.setStockQuantity(1);
    }

    @Test
    void uploadStoresTheImageUnderANewKeyAndDeletesTheOldOne() {
        product.setImageKey("products/old.png");
        storage.objects.put("products/old.png", new byte[] {1});
        givenTheProductExists();

        ProductResponse response = service.upload(product.getId(), PNG);

        assertThat(product.getImageKey()).startsWith("products/" + product.getId() + "/").endsWith(".png");
        assertThat(storage.objects).containsOnlyKeys(product.getImageKey());   // old one gone
        assertThat(response.imageUrl()).contains(product.getImageKey());
    }

    @Test
    void whenTheDatabaseUpdateFailsTheNewObjectIsRemovedAndTheOldOneKept() {
        product.setImageKey("products/old.png");
        storage.objects.put("products/old.png", new byte[] {1});
        givenTheProductExists();
        doThrow(new OptimisticLockingFailureException("someone else changed it"))
                .when(transactionManager).commit(any());

        assertThatThrownBy(() -> service.upload(product.getId(), PNG))
                .isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(storage.objects).containsOnlyKeys("products/old.png");   // nothing left behind
    }

    @Test
    void aFileThatIsNotAnImageIsRefusedBeforeAnythingIsStored() {
        byte[] html = "<html><script>alert(1)</script></html>".getBytes();

        assertThatThrownBy(() -> service.upload(product.getId(), html))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getSlug()).isEqualTo("validation-error"));
        assertThat(storage.objects).isEmpty();
    }

    @Test
    void aFileOverFiveMegabytesIsRefused() {
        byte[] big = Arrays.copyOf(PNG, 5 * 1024 * 1024 + 1);

        assertThatThrownBy(() -> service.upload(product.getId(), big))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getSlug()).isEqualTo("file-too-large"));
        assertThat(storage.objects).isEmpty();
    }

    @Test
    void anUnknownProductGetsNoObjectInTheBucket() {
        UUID missing = UUID.randomUUID();
        when(repository.findByIdAndActiveTrue(missing)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.upload(missing, PNG))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getSlug()).isEqualTo("product-not-found"));
        assertThat(storage.objects).isEmpty();
    }

    @Test
    void deleteRemovesTheObjectAndTheKey() {
        product.setImageKey("products/current.png");
        storage.objects.put("products/current.png", new byte[] {1});
        givenTheProductExists();

        service.deleteImage(product.getId());

        assertThat(product.getImageKey()).isNull();
        assertThat(storage.objects).isEmpty();
    }

    @Test
    void deletingWhenThereIsNoImageIsImageNotFound() {
        givenTheProductExists();

        assertThatThrownBy(() -> service.deleteImage(product.getId()))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getSlug()).isEqualTo("image-not-found"));
    }

    private void givenTheProductExists() {
        when(repository.findByIdAndActiveTrue(product.getId())).thenReturn(Optional.of(product));
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }
}
