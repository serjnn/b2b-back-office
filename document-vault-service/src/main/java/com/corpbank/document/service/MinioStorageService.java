package com.corpbank.document.service;

import com.corpbank.document.config.DossierProperties;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

@Service
public class MinioStorageService {

    private final MinioClient minioClient;
    private final DossierProperties properties;
    private volatile boolean bucketVerified = false;

    public MinioStorageService(MinioClient minioClient, DossierProperties properties) {
        this.minioClient = minioClient;
        this.properties = properties;
    }

    public String buildObjectKey(UUID dealId, String docType, int version) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        return String.format("%d/%02d/%s/%s_v%d.pdf",
                today.getYear(), today.getMonthValue(), dealId, docType, version);
    }

    public void upload(String objectKey, byte[] content, String contentType) {
        ensureBucketExists();
        String effectiveContentType = (contentType != null && !contentType.isBlank())
                ? contentType
                : "application/pdf";
        try (ByteArrayInputStream stream = new ByteArrayInputStream(content)) {
            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(properties.minioBucket())
                    .object(objectKey)
                    .stream(stream, content.length, -1)
                    .contentType(effectiveContentType)
                    .build());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to upload document to MinIO key=" + objectKey, ex);
        }
    }

    public byte[] download(String objectKey) {
        try (InputStream is = minioClient.getObject(GetObjectArgs.builder()
                .bucket(properties.minioBucket())
                .object(objectKey)
                .build())) {
            return is.readAllBytes();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to download document from MinIO key=" + objectKey, ex);
        }
    }

    private void ensureBucketExists() {
        if (bucketVerified) {
            return;
        }
        synchronized (this) {
            if (bucketVerified) {
                return;
            }
            try {
                boolean exists = minioClient.bucketExists(BucketExistsArgs.builder()
                        .bucket(properties.minioBucket())
                        .build());
                if (!exists) {
                    minioClient.makeBucket(MakeBucketArgs.builder()
                            .bucket(properties.minioBucket())
                            .build());
                }
                bucketVerified = true;
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to ensure MinIO bucket exists: " + properties.minioBucket(), ex);
            }
        }
    }
}
