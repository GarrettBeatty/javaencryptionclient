package com.example;

import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.kms.KmsClient;
import software.amazon.awssdk.services.kms.model.*;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import software.amazon.encryption.s3.S3EncryptionClient;
import software.amazon.awssdk.services.s3.model.SdkPartType;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.Scanner;

/**
 * Demonstrates AWS S3 Multipart Upload with client-side encryption using S3 Encryption Client.
 * 
 * This application:
 * 1. Creates a KMS key for encryption
 * 2. Creates a test S3 bucket
 * 3. Encrypts and uploads a test object using multipart upload (automatic encryption)
 * 4. Retrieves and decrypts individual parts by part number (automatic decryption)
 * 5. Cleans up resources
 */
public class S3PartGetDemo {

    private static final Region REGION = Region.US_EAST_1;
    private static final int PART_SIZE = 5 * 1024 * 1024; // 5 MB (minimum size for multipart upload)
    private static final int NUM_PARTS = 3;

    /**
     * Helper class to track byte boundaries for each uploaded part.
     * Required for byte-range retrieval with encrypted objects.
     */
    private static class PartBoundary {
        final int partNumber;
        final long startByte;
        final long endByte;
        final long size;

        PartBoundary(int partNumber, long startByte, long endByte) {
            this.partNumber = partNumber;
            this.startByte = startByte;
            this.endByte = endByte;
            this.size = endByte - startByte + 1;
        }

        @Override
        public String toString() {
            return String.format("Part %d: bytes %d-%d (size: %d bytes, %.2f MB)", 
                    partNumber, startByte, endByte, size, size / 1024.0 / 1024.0);
        }
    }

    public static void main(String[] args) {
        // Allow user to provide KMS key ARN as argument, or create one
        String kmsKeyArn = args.length > 0 ? args[0] : null;

        // Generate unique bucket and object names
        String bucketName = "s3-part-get-demo-" + UUID.randomUUID().toString().substring(0, 8);
        String objectKey = "test-object.txt";

        System.out.println("=".repeat(80));
        System.out.println("AWS S3 Multipart Upload with S3 Encryption Client Demonstration");
        System.out.println("=".repeat(80));
        System.out.println();

        // Get user's choice of retrieval method
        String retrievalMethod;
        try (Scanner scanner = new Scanner(System.in)) {
            System.out.println("Select part retrieval method:");
            System.out.println("  1. range - Retrieve by byte range (recommended, works with encryption)");
            System.out.println("  2. part  - Retrieve by part number (may fail with encrypted objects)");
            System.out.print("\nEnter your choice (range/part): ");
            
            retrievalMethod = scanner.nextLine().trim().toLowerCase();
            
            // Validate input
            while (!retrievalMethod.equals("range") && !retrievalMethod.equals("part")) {
                System.out.print("Invalid choice. Please enter 'range' or 'part': ");
                retrievalMethod = scanner.nextLine().trim().toLowerCase();
            }
            
            System.out.println("\n✓ Selected method: " + retrievalMethod.toUpperCase());
            
            // Warning for part number method
            if (retrievalMethod.equals("part")) {
                System.out.println("\n⚠ WARNING: Part number retrieval does NOT work with S3 Encryption Client!");
                System.out.println("  This method will likely fail with a NullPointerException because");
                System.out.println("  the encryption metadata (cryptoRange) is not available for individual parts.");
                System.out.println("  Use 'range' method instead for encrypted objects.\n");
            }
            System.out.println();
        }

        // Create KMS client
        try (KmsClient kmsClient = KmsClient.builder()
                .region(REGION)
                .credentialsProvider(DefaultCredentialsProvider.create())
                .build()) {

            String keyId = null;
            S3Client s3EncryptionClient = null;
            S3Client plainS3Client = null;
            
            try {
                // Step 0: Create or use existing KMS key
                if (kmsKeyArn == null) {
                    keyId = createKmsKey(kmsClient);
                    kmsKeyArn = getKeyArn(kmsClient, keyId);
                }
                System.out.println("Using KMS Key: " + kmsKeyArn + "\n");

                // Create a plain S3 client for bucket operations
                plainS3Client = S3Client.builder()
                        .region(REGION)
                        .credentialsProvider(DefaultCredentialsProvider.create())
                        .build();

                // Set default AWS region for SDK clients (required for S3EncryptionClient's internal clients)
                System.setProperty("aws.region", REGION.id());

                // Create S3 Encryption Client - this wraps the S3 client with automatic encryption
                // Note: Only use kmsKeyId, not keyring. Setting both causes an error.
                s3EncryptionClient = S3EncryptionClient.builder()
                        .kmsKeyId(kmsKeyArn)
                        .enableLegacyUnauthenticatedModes(true)
                        .enableDelayedAuthenticationMode(true)  // Required for objects > 64MB
                        .build();

                // Step 1: Create bucket (use plain client for bucket operations)
                createBucket(plainS3Client, bucketName);

                // Step 2: Upload object using multipart upload with automatic encryption
                Map<Integer, PartBoundary> partBoundaries = 
                        multipartUploadWithEncryption(s3EncryptionClient, bucketName, objectKey);

                // Step 3: Get full object info
                getObjectInfo(s3EncryptionClient, bucketName, objectKey);

                // Step 4: Retrieve and automatically decrypt individual parts
                System.out.println("\n" + "=".repeat(80));
                if (retrievalMethod.equals("range")) {
                    System.out.println("ENCRYPTED PART RETRIEVAL WITH AUTOMATIC DECRYPTION (BYTE RANGES)");
                } else {
                    System.out.println("ENCRYPTED PART RETRIEVAL WITH AUTOMATIC DECRYPTION (PART NUMBERS)");
                }
                System.out.println("=".repeat(80));

                // Retrieve each part using the selected method
                for (Map.Entry<Integer, PartBoundary> entry : partBoundaries.entrySet()) {
                    PartBoundary boundary = entry.getValue();
                    
                    if (retrievalMethod.equals("range")) {
                        // Retrieve by byte range (works with encryption)
                        getObjectByByteRange(s3EncryptionClient, bucketName, objectKey, 
                                boundary.partNumber, boundary.startByte, boundary.endByte);
                    } else {
                        // Retrieve by part number (may fail with encryption)
                        getObjectByPartNumber(s3EncryptionClient, bucketName, objectKey, 
                                boundary.partNumber);
                    }
                }

                System.out.println("\n" + "=".repeat(80));
                System.out.println("SUCCESS: All encrypted operations completed successfully!");
                System.out.println("=".repeat(80));

            } finally {
                // Step 5: Cleanup
                if (plainS3Client != null) {
                    cleanup(plainS3Client, bucketName, objectKey);
                    plainS3Client.close();
                }
                
                if (s3EncryptionClient != null) {
                    s3EncryptionClient.close();
                }
                
                // Cleanup KMS key if we created it
                if (keyId != null) {
                    cleanupKmsKey(kmsClient, keyId);
                }
            }

        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }

    /**
     * Creates a KMS key for encryption.
     */
    private static String createKmsKey(KmsClient kmsClient) {
        System.out.println("Step 0: Creating KMS key for encryption");
        
        CreateKeyRequest createKeyRequest = CreateKeyRequest.builder()
                .description("Key for S3 Encryption Client demo")
                .keyUsage(KeyUsageType.ENCRYPT_DECRYPT)
                .origin(OriginType.AWS_KMS)
                .build();

        CreateKeyResponse createKeyResponse = kmsClient.createKey(createKeyRequest);
        String keyId = createKeyResponse.keyMetadata().keyId();
        
        System.out.println("  ✓ KMS key created: " + keyId);
        return keyId;
    }

    /**
     * Gets the ARN for a KMS key.
     */
    private static String getKeyArn(KmsClient kmsClient, String keyId) {
        DescribeKeyRequest describeKeyRequest = DescribeKeyRequest.builder()
                .keyId(keyId)
                .build();
        
        DescribeKeyResponse describeKeyResponse = kmsClient.describeKey(describeKeyRequest);
        return describeKeyResponse.keyMetadata().arn();
    }

    /**
     * Creates test content for a specific part.
     * For encrypted multipart uploads, part sizes must be multiples of 16 bytes (except the last part).
     */
    private static byte[] createPartContent(int partNumber) {
        // For non-last parts, create exactly PART_SIZE bytes
        // For the last part, create a smaller amount
        int targetSize = (partNumber == NUM_PARTS) ? (PART_SIZE / 2) : PART_SIZE;
        
        StringBuilder content = new StringBuilder();
        content.append("=".repeat(80)).append("\n");
        content.append(String.format("PART %d OF %d - ENCRYPTED WITH S3 ENCRYPTION CLIENT\n", 
                partNumber, NUM_PARTS));
        content.append("=".repeat(80)).append("\n\n");

        // Create a repeating line pattern
        String linePattern = String.format("Part %d: This data is automatically encrypted. ", partNumber) +
                "The quick brown fox jumps over the lazy dog. " +
                "Lorem ipsum dolor sit amet, consectetur adipiscing elit. " +
                UUID.randomUUID().toString() + "\n";
        
        // Fill content to reach target size
        int lineNumber = 1;
        while (content.length() < targetSize - 200) { // Leave room for footer
            content.append(String.format("Line %04d: ", lineNumber)).append(linePattern);
            lineNumber++;
        }

        content.append("\n").append("=".repeat(80)).append("\n");
        content.append(String.format("End of Encrypted Part %d\n", partNumber));
        content.append("=".repeat(80)).append("\n");

        byte[] bytes = content.toString().getBytes(StandardCharsets.UTF_8);
        
        // For non-last parts, ensure size is exactly PART_SIZE (multiple of 16)
        if (partNumber != NUM_PARTS) {
            byte[] exactSizeBytes = new byte[PART_SIZE];
            System.arraycopy(bytes, 0, exactSizeBytes, 0, Math.min(bytes.length, PART_SIZE));
            // Fill any remaining space with padding if needed
            if (bytes.length < PART_SIZE) {
                for (int i = bytes.length; i < PART_SIZE; i++) {
                    exactSizeBytes[i] = (byte) ' ';
                }
            }
            return exactSizeBytes;
        }
        
        return bytes;
    }

    /**
     * Creates an S3 bucket.
     */
    private static void createBucket(S3Client s3Client, String bucketName) {
        System.out.println("Step 1: Creating S3 bucket");
        System.out.println("  Bucket name: " + bucketName);
        System.out.println("  Region: " + REGION);

        try {
            CreateBucketRequest createBucketRequest = CreateBucketRequest.builder()
                    .bucket(bucketName)
                    .build();

            s3Client.createBucket(createBucketRequest);
            System.out.println("  ✓ Bucket created successfully\n");

            // Wait a moment for bucket to be ready
            Thread.sleep(2000);

        } catch (BucketAlreadyExistsException | BucketAlreadyOwnedByYouException e) {
            System.out.println("  ✓ Bucket already exists\n");
        } catch (Exception e) {
            throw new RuntimeException("Failed to create bucket: " + e.getMessage(), e);
        }
    }

    /**
     * Uploads an object using multipart upload.
     * The S3 Encryption Client automatically encrypts each part before upload.
     * Returns a map of part boundaries for byte-range retrieval.
     */
    private static Map<Integer, PartBoundary> multipartUploadWithEncryption(S3Client s3EncryptionClient, 
                                                      String bucketName, String objectKey) {
        System.out.println("Step 2: Uploading object using multipart upload");
        System.out.println("  Object key: " + objectKey);
        System.out.println("  Number of parts: " + NUM_PARTS);
        System.out.println("  Part size: ~" + (PART_SIZE / 1024 / 1024) + " MB");
        System.out.println("  Encryption: Automatic (client-side with S3 Encryption Client)");

        // Step 2a: Initiate multipart upload
        CreateMultipartUploadRequest createMultipartUploadRequest = 
                CreateMultipartUploadRequest.builder()
                .bucket(bucketName)
                .key(objectKey)
                .build();

        CreateMultipartUploadResponse createMultipartUploadResponse = 
                s3EncryptionClient.createMultipartUpload(createMultipartUploadRequest);
        String uploadId = createMultipartUploadResponse.uploadId();
        
        System.out.println("  Upload ID: " + uploadId);
        System.out.println("  Multipart upload initiated\n");

        List<CompletedPart> completedParts = new ArrayList<>();
        Map<Integer, PartBoundary> partBoundaries = new LinkedHashMap<>();
        long currentOffset = 0;

        try {
            // Step 2b: Upload each part (automatic encryption by S3 Encryption Client)
            for (int partNumber = 1; partNumber <= NUM_PARTS; partNumber++) {
                System.out.println("  Uploading Part " + partNumber + "...");
                
                byte[] partContent = createPartContent(partNumber);
                long partSize = partContent.length;
                System.out.println("    Plaintext size: " + 
                        (partSize / 1024 / 1024.0) + " MB");

                // Track part boundaries for byte-range retrieval
                long startByte = currentOffset;
                long endByte = currentOffset + partSize - 1;
                partBoundaries.put(partNumber, new PartBoundary(partNumber, startByte, endByte));
                currentOffset += partSize;

                // Upload part - S3 Encryption Client automatically encrypts before upload
                UploadPartRequest.Builder uploadPartRequestBuilder = UploadPartRequest.builder()
                        .bucket(bucketName)
                        .key(objectKey)
                        .uploadId(uploadId)
                        .partNumber(partNumber);
                
                // For the last part, set sdkPartType to LAST
                if (partNumber == NUM_PARTS) {
                    uploadPartRequestBuilder.sdkPartType(SdkPartType.LAST);
                }
                
                UploadPartRequest uploadPartRequest = uploadPartRequestBuilder.build();

                UploadPartResponse uploadPartResponse = s3EncryptionClient.uploadPart(
                        uploadPartRequest,
                        RequestBody.fromBytes(partContent));

                CompletedPart completedPart = CompletedPart.builder()
                        .partNumber(partNumber)
                        .eTag(uploadPartResponse.eTag())
                        .build();

                completedParts.add(completedPart);
                System.out.println("    ✓ Part " + partNumber + 
                        " uploaded and encrypted (ETag: " + uploadPartResponse.eTag() + ")");
            }

            // Step 2c: Complete multipart upload
            System.out.println("\n  Completing multipart upload...");
            
            CompletedMultipartUpload completedMultipartUpload = CompletedMultipartUpload.builder()
                    .parts(completedParts)
                    .build();

            CompleteMultipartUploadRequest completeMultipartUploadRequest = 
                    CompleteMultipartUploadRequest.builder()
                    .bucket(bucketName)
                    .key(objectKey)
                    .uploadId(uploadId)
                    .multipartUpload(completedMultipartUpload)
                    .build();

            CompleteMultipartUploadResponse completeMultipartUploadResponse = 
                    s3EncryptionClient.completeMultipartUpload(completeMultipartUploadRequest);

            System.out.println("  ✓ Multipart upload completed successfully");
            System.out.println("  Final ETag: " + completeMultipartUploadResponse.eTag());
            
            // Display part boundaries for reference
            System.out.println("\n  Part Boundaries (for byte-range retrieval):");
            for (PartBoundary boundary : partBoundaries.values()) {
                System.out.println("    " + boundary);
            }
            
            return partBoundaries;

        } catch (Exception e) {
            // If upload fails, abort the multipart upload
            System.err.println("  ✗ Error during multipart upload, aborting...");
            
            AbortMultipartUploadRequest abortMultipartUploadRequest = 
                    AbortMultipartUploadRequest.builder()
                    .bucket(bucketName)
                    .key(objectKey)
                    .uploadId(uploadId)
                    .build();
            
            s3EncryptionClient.abortMultipartUpload(abortMultipartUploadRequest);
            throw new RuntimeException("Multipart upload failed: " + e.getMessage(), e);
        }
    }

    /**
     * Gets and displays information about the object.
     */
    private static void getObjectInfo(S3Client s3EncryptionClient, String bucketName, String objectKey) {
        System.out.println("\nStep 3: Getting object metadata");

        HeadObjectRequest headObjectRequest = HeadObjectRequest.builder()
                .bucket(bucketName)
                .key(objectKey)
                .build();

        HeadObjectResponse headObjectResponse = s3EncryptionClient.headObject(headObjectRequest);
        
        System.out.println("  Content Length: " + headObjectResponse.contentLength() + " bytes" +
                " (" + (headObjectResponse.contentLength() / 1024.0 / 1024.0) + " MB)");
        System.out.println("  Content Type: " + headObjectResponse.contentType());
        System.out.println("  ETag: " + headObjectResponse.eTag());
        System.out.println("  Last Modified: " + headObjectResponse.lastModified());
        System.out.println("  Parts Count: " + headObjectResponse.partsCount());
        System.out.println("  Encryption: Client-side (transparent with S3 Encryption Client)");
    }

    /**
     * Retrieves an object part using byte-range requests.
     * This method works with encrypted objects, unlike partNumber retrieval.
     * The S3 Encryption Client automatically decrypts the requested byte range.
     * 
     * NOTE: This is the recommended approach for retrieving parts of encrypted objects.
     * Using partNumber directly does not work with S3 Encryption Client because the
     * encryption metadata (cryptoRange) is not available for individual parts.
     */
    private static void getObjectByByteRange(S3Client s3EncryptionClient, String bucketName, 
                                             String objectKey, int partNumber, 
                                             long startByte, long endByte) {
        System.out.println("\n" + "-".repeat(80));
        System.out.println("Retrieving Part " + partNumber + " using Byte Range: " + 
                startByte + "-" + endByte);

        // Use Range header to request specific bytes
        String rangeHeader = String.format("bytes=%d-%d", startByte, endByte);
        
        GetObjectRequest getObjectRequest = GetObjectRequest.builder()
                .bucket(bucketName)
                .key(objectKey)
                .range(rangeHeader)
                .build();

        try (ResponseInputStream<GetObjectResponse> responseStream = 
                s3EncryptionClient.getObject(getObjectRequest)) {
            GetObjectResponse response = responseStream.response();

            System.out.println("  Part Info:");
            System.out.println("    Byte Range: " + rangeHeader);
            System.out.println("    Content Length: " + response.contentLength() + " bytes" +
                    " (" + (response.contentLength() / 1024.0 / 1024.0) + " MB)");
            System.out.println("    Content Range: " + response.contentRange());
            System.out.println("    ETag: " + response.eTag());

            // Read content (automatically decrypted by S3 Encryption Client)
            String content = readInputStream(responseStream);
            
            System.out.println("  ✓ Part " + partNumber + " retrieved and automatically decrypted via byte range");
            
            System.out.println("\n  Decrypted Content Preview:");
            System.out.println("  " + "─".repeat(78));
            
            // Display first few lines of the part
            String[] lines = content.split("\n");
            int linesToShow = Math.min(15, lines.length);
            
            for (int i = 0; i < linesToShow; i++) {
                String line = lines[i];
                if (line.length() > 76) {
                    line = line.substring(0, 76) + "...";
                }
                System.out.println("  " + line);
            }
            
            if (lines.length > linesToShow) {
                System.out.println("  ... (" + (lines.length - linesToShow) + " more lines)");
            }
            
            System.out.println("  " + "─".repeat(78));

        } catch (IOException e) {
            System.err.println("  ✗ Error reading response: " + e.getMessage());
            throw new RuntimeException(e);
        }
    }

    /**
     * Retrieves an object part by part number.
     * 
     * NOTE: This method does NOT work with S3 Encryption Client for encrypted objects!
     * When you retrieve by partNumber, the encryption client cannot access the encryption
     * metadata (cryptoRange) needed for decryption, resulting in a NullPointerException.
     * 
     * For encrypted objects, use getObjectByByteRange() instead.
     * This method is kept for reference and educational purposes.
     * 
     * @deprecated Use getObjectByByteRange() for encrypted objects
     */
    @Deprecated
    private static void getObjectByPartNumber(S3Client s3EncryptionClient, String bucketName, 
                                              String objectKey, int partNumber) {
        System.out.println("\n" + "-".repeat(80));
        System.out.println("Retrieving Part Number: " + partNumber);

        GetObjectRequest getObjectRequest = GetObjectRequest.builder()
                .bucket(bucketName)
                .key(objectKey)
                .partNumber(partNumber)
                .build();

        try (ResponseInputStream<GetObjectResponse> responseStream = 
                s3EncryptionClient.getObject(getObjectRequest)) {
            GetObjectResponse response = responseStream.response();

            System.out.println("  Part Info:");
            System.out.println("    Content Length: " + response.contentLength() + " bytes" +
                    " (" + (response.contentLength() / 1024.0 / 1024.0) + " MB)");
            System.out.println("    ETag: " + response.eTag());

            // Read content (automatically decrypted by S3 Encryption Client)
            String content = readInputStream(responseStream);
            
            System.out.println("  ✓ Part " + partNumber + " retrieved and automatically decrypted");
            
            System.out.println("\n  Decrypted Content Preview:");
            System.out.println("  " + "─".repeat(78));
            
            // Display first few lines of the part
            String[] lines = content.split("\n");
            int linesToShow = Math.min(15, lines.length);
            
            for (int i = 0; i < linesToShow; i++) {
                String line = lines[i];
                if (line.length() > 76) {
                    line = line.substring(0, 76) + "...";
                }
                System.out.println("  " + line);
            }
            
            if (lines.length > linesToShow) {
                System.out.println("  ... (" + (lines.length - linesToShow) + " more lines)");
            }
            
            System.out.println("  " + "─".repeat(78));

        } catch (IOException e) {
            System.err.println("  ✗ Error reading response: " + e.getMessage());
            throw new RuntimeException(e);
        }
    }

    /**
     * Reads an input stream and returns its content as a string.
     */
    private static String readInputStream(ResponseInputStream<GetObjectResponse> inputStream) throws IOException {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            StringBuilder content = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                content.append(line).append("\n");
            }
            return content.toString();
        }
    }

    /**
     * Cleans up by deleting the object and bucket.
     */
    private static void cleanup(S3Client s3Client, String bucketName, String objectKey) {
        System.out.println("\n" + "=".repeat(80));
        System.out.println("CLEANUP");
        System.out.println("=".repeat(80));

        try {
            // Delete object
            System.out.println("Deleting object: " + objectKey);
            DeleteObjectRequest deleteObjectRequest = DeleteObjectRequest.builder()
                    .bucket(bucketName)
                    .key(objectKey)
                    .build();
            s3Client.deleteObject(deleteObjectRequest);
            System.out.println("  ✓ Object deleted successfully");

            // Delete bucket
            System.out.println("Deleting bucket: " + bucketName);
            DeleteBucketRequest deleteBucketRequest = DeleteBucketRequest.builder()
                    .bucket(bucketName)
                    .build();
            s3Client.deleteBucket(deleteBucketRequest);
            System.out.println("  ✓ Bucket deleted successfully");

        } catch (Exception e) {
            System.err.println("  ✗ Error during cleanup: " + e.getMessage());
            System.err.println("  You may need to manually delete:");
            System.err.println("    - Object: s3://" + bucketName + "/" + objectKey);
            System.err.println("    - Bucket: " + bucketName);
        }
    }

    /**
     * Schedules KMS key for deletion.
     */
    private static void cleanupKmsKey(KmsClient kmsClient, String keyId) {
        try {
            System.out.println("Scheduling KMS key for deletion: " + keyId);
            
            ScheduleKeyDeletionRequest scheduleKeyDeletionRequest = 
                    ScheduleKeyDeletionRequest.builder()
                    .keyId(keyId)
                    .pendingWindowInDays(7) // Minimum waiting period
                    .build();
            
            kmsClient.scheduleKeyDeletion(scheduleKeyDeletionRequest);
            System.out.println("  ✓ KMS key scheduled for deletion in 7 days");
            System.out.println("  Note: Key can be recovered during this period if needed");
            
        } catch (Exception e) {
            System.err.println("  ✗ Error scheduling key deletion: " + e.getMessage());
            System.err.println("  You may need to manually delete key: " + keyId);
        }
    }
}
