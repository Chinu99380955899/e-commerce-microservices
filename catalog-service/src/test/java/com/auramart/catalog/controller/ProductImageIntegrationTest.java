package com.auramart.catalog.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auramart.catalog.TestcontainersConfiguration;
import com.auramart.catalog.config.ImageProperties;
import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Steps 4.6-4.7 against a real S3 server (SeaweedFS in Docker). The pre-signed URLs are checked from
 * the outside with a plain HTTP client, the way a browser would use them.
 */
@SpringBootTest(properties = "spring.datasource.password=unused-by-testcontainers")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ProductImageIntegrationTest {

    private static final String BASE = "/api/v1/products";
    private static final String PROBLEMS = "https://auramart.dev/problems/";
    /** A real 1x1 pixel PNG. */
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==");

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private S3Client s3;

    @Autowired
    private S3Presigner presigner;

    @Autowired
    private ImageProperties props;

    @Test
    void anUploadedImageCanBeDownloadedThroughItsPresignedUrl() throws Exception {
        String id = createProduct();
        mvc.perform(get(BASE + "/" + id)).andExpect(jsonPath("$.imageUrl").value(nullValue()));   // cached, no image

        String imageUrl = uploadAndGetUrl(id);

        HttpResponse<byte[]> download = http.send(HttpRequest.newBuilder(URI.create(imageUrl)).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).isEqualTo(PNG);
        assertThat(download.headers().firstValue("Content-Type")).hasValue("image/png");

        // The upload evicted the cached product, so the next read already shows the image.
        mvc.perform(get(BASE + "/" + id)).andExpect(jsonPath("$.imageUrl").isNotEmpty());
    }

    @Test
    void theBucketIsPrivateAndTheSignatureIsChecked() throws Exception {
        String imageUrl = uploadAndGetUrl(createProduct());
        URI withoutSignature = URI.create(imageUrl.substring(0, imageUrl.indexOf('?')));

        assertThat(statusOf(withoutSignature)).isEqualTo(403);
        assertThat(statusOf(URI.create(tamperWithSignature(imageUrl)))).isEqualTo(403);
        assertThat(statusOf(URI.create(imageUrl))).isEqualTo(200);
    }

    @Test
    void anExpiredUrlIsRefused() throws Exception {
        String key = keyOf(uploadAndGetUrl(createProduct()));
        URI shortLived = presigner.presignGetObject(presign -> presign
                        .signatureDuration(Duration.ofSeconds(4))
                        .getObjectRequest(request -> request.bucket(props.bucket()).key(key)))
                .url().toURI();

        assertThat(statusOf(shortLived)).isEqualTo(200);
        Thread.sleep(6500);
        assertThat(statusOf(shortLived)).isEqualTo(403);
    }

    @Test
    void replacingTheImageDeletesTheOldObject() throws Exception {
        String id = createProduct();
        String first = keyOf(uploadAndGetUrl(id));
        String second = keyOf(uploadAndGetUrl(id));

        assertThat(second).isNotEqualTo(first);
        assertThat(exists(first)).isFalse();
        assertThat(exists(second)).isTrue();
    }

    @Test
    void deleteRemovesTheObjectAndTheUrl() throws Exception {
        String id = createProduct();
        String key = keyOf(uploadAndGetUrl(id));

        mvc.perform(delete(BASE + "/" + id + "/image")).andExpect(status().isNoContent());

        mvc.perform(get(BASE + "/" + id)).andExpect(jsonPath("$.imageUrl").value(nullValue()));
        assertThat(exists(key)).isFalse();
        mvc.perform(delete(BASE + "/" + id + "/image"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(PROBLEMS + "image-not-found"));
    }

    @Test
    void aFileThatIsNotAnImageIsRefusedEvenWhenItClaimsToBeOne() throws Exception {
        String id = createProduct();
        byte[] html = "<html><script>alert(1)</script></html>".getBytes();

        upload(id, new MockMultipartFile("file", "cat.png", "image/png", html))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(PROBLEMS + "validation-error"));
        assertThat(objectsUnder("products/" + id + "/")).isEmpty();
    }

    @Test
    void aRequestWithoutTheFilePartIsAValidationError() throws Exception {
        String id = createProduct();

        upload(id, new MockMultipartFile("photo", "cat.png", "image/png", PNG))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.file").value("is required"));
    }

    @Test
    void anUploadForAnUnknownProductIsNotFoundAndStoresNothing() throws Exception {
        UUID missing = UUID.randomUUID();

        upload(missing.toString(), new MockMultipartFile("file", "cat.png", "image/png", PNG))
                .andExpect(status().isNotFound());
        assertThat(objectsUnder("products/" + missing + "/")).isEmpty();
    }

    private ResultActions upload(String id, MockMultipartFile file) throws Exception {
        return mvc.perform(multipart(HttpMethod.PUT, BASE + "/" + id + "/image").file(file));
    }

    private String uploadAndGetUrl(String id) throws Exception {
        String json = upload(id, new MockMultipartFile("file", "photo.png", "image/png", PNG))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.imageUrl");
    }

    private String createProduct() throws Exception {
        String body = """
                {"sku":"IMG-%s","name":"Image Test Lamp","description":"Used in image tests","category":"home",
                 "brand":"AuraTest","price":799.00,"currency":"INR","stockQuantity":2}
                """.formatted(UUID.randomUUID().toString().toUpperCase());
        String json = mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    /** Path-style URL: /<bucket>/<key>?X-Amz-... */
    private String keyOf(String url) {
        return URI.create(url).getPath().substring(("/" + props.bucket() + "/").length());
    }

    /** Changes the last character of the signature, keeping its length. */
    private static String tamperWithSignature(String url) {
        int start = url.indexOf("X-Amz-Signature=") + "X-Amz-Signature=".length();
        int end = url.indexOf('&', start) < 0 ? url.length() : url.indexOf('&', start);
        char flipped = url.charAt(end - 1) == '0' ? '1' : '0';
        return url.substring(0, end - 1) + flipped + url.substring(end);
    }

    private int statusOf(URI uri) throws Exception {
        return http.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private boolean exists(String key) {
        try {
            s3.headObject(request -> request.bucket(props.bucket()).key(key));
            return true;
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return false;
            }
            throw ex;
        }
    }

    private List<String> objectsUnder(String prefix) {
        return s3.listObjectsV2(request -> request.bucket(props.bucket()).prefix(prefix))
                .contents().stream().map(S3Object::key).toList();
    }
}
