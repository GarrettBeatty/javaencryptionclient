# AWS S3 Multipart Upload with Client-Side Encryption

This project demonstrates how to use the AWS SDK for Java v2 with AWS Encryption SDK to perform encrypted multipart uploads to Amazon S3, then retrieve and decrypt individual parts by part number.

## Features

- **KMS Key Management**: Automatically creates a KMS key for encryption or uses an existing one
- **Client-Side Encryption**: Encrypts data before uploading to S3 using AWS Encryption SDK
- **Multipart Upload**: Uploads large encrypted objects in parts (minimum 5MB per part)
- **Part Retrieval by Number**: Retrieves individual encrypted parts and decrypts them
- **Encryption Context**: Uses encryption context for additional security and integrity verification
- **Automatic Cleanup**: Deletes test resources and schedules KMS key deletion

## Architecture

```
┌─────────────────────────────────────────────────────────────────┐
│                    Client-Side Encryption Flow                   │
└─────────────────────────────────────────────────────────────────┘

Upload Flow:
  Plaintext Data → AWS Encryption SDK (encrypt with KMS) → 
  Encrypted Data → S3 Multipart Upload → Stored in S3

Download Flow:
  S3 Download → Encrypted Data → AWS Encryption SDK (decrypt with KMS) → 
  Plaintext Data → Display
```

## Prerequisites

### 1. Java Development Kit (JDK)
- Java 17 or higher
- Verify installation: `java -version`

### 2. Apache Maven
- Maven 3.6 or higher
- Verify installation: `mvn -version`

### 3. AWS Credentials
You need AWS credentials configured with both S3 and KMS permissions. The application uses the AWS SDK's default credential provider chain:

1. **Environment variables**: `AWS_ACCESS_KEY_ID` and `AWS_SECRET_ACCESS_KEY`
2. **AWS credentials file**: `~/.aws/credentials`
3. **AWS CLI configuration**: Run `aws configure`
4. **IAM role** (if running on AWS EC2/ECS/Lambda)

#### Required IAM Permissions
```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": [
        "s3:CreateBucket",
        "s3:PutObject",
        "s3:GetObject",
        "s3:DeleteObject",
        "s3:DeleteBucket",
        "s3:ListBucket"
      ],
      "Resource": [
        "arn:aws:s3:::s3-part-get-demo-*",
        "arn:aws:s3:::s3-part-get-demo-*/*"
      ]
    },
    {
      "Effect": "Allow",
      "Action": [
        "kms:CreateKey",
        "kms:DescribeKey",
        "kms:Encrypt",
        "kms:Decrypt",
        "kms:GenerateDataKey",
        "kms:ScheduleKeyDeletion"
      ],
      "Resource": "*"
    }
  ]
}
```

### 4. AWS CLI (Optional but Recommended)
Install and configure the AWS CLI to easily set up credentials:
```bash
aws configure
```

## Project Structure

```
s3-part-get-demo/
├── pom.xml                                    # Maven configuration
├── README.md                                  # This file
├── .gitignore                                 # Git ignore rules
└── src/
    └── main/
        └── java/
            └── com/
                └── example/
                    └── S3PartGetDemo.java     # Main application
```

## Installation & Setup

1. **Navigate to the project directory**:
   ```bash
   cd s3-part-get-demo
   ```

2. **Install dependencies**:
   ```bash
   mvn clean install
   ```

## Running the Application

### Method 1: Auto-create KMS Key (Recommended for Testing)
The application will automatically create a new KMS key:
```bash
mvn compile exec:java
```

### Method 2: Use Existing KMS Key
Provide your KMS key ARN as an argument:
```bash
mvn compile exec:java -Dexec.args="arn:aws:kms:us-east-1:123456789012:key/your-key-id"
```

### Method 3: Build JAR and Run
```bash
# Build
mvn clean package

# Run with auto-created key
java -cp target/s3-part-get-demo-1.0-SNAPSHOT.jar com.example.S3PartGetDemo

# Run with existing key
java -cp target/s3-part-get-demo-1.0-SNAPSHOT.jar com.example.S3PartGetDemo "arn:aws:kms:us-east-1:123456789012:key/your-key-id"
```

## Expected Output

When you run the application, you should see output similar to:

```
================================================================================
AWS S3 Multipart Upload with Client-Side Encryption Demonstration
================================================================================

Step 0: Creating KMS key for encryption
  ✓ KMS key created: 12345678-1234-1234-1234-123456789012
Using KMS Key: arn:aws:kms:us-east-1:123456789012:key/12345678-1234-1234-1234-123456789012

Step 1: Creating S3 bucket
  Bucket name: s3-part-get-demo-a1b2c3d4
  Region: US_EAST_1
  ✓ Bucket created successfully

Step 2: Uploading encrypted object using multipart upload
  Object key: test-object.txt
  Number of parts: 3
  Part size (before encryption): ~5 MB
  Upload ID: ...
  Multipart upload initiated with encryption

  Processing Part 1...
    Plaintext size: 5.24 MB
    Encrypted size: 5.24 MB
    ✓ Encrypted part 1 uploaded (ETag: "...")
  ...

================================================================================
ENCRYPTED PART RETRIEVAL AND DECRYPTION DEMONSTRATIONS
================================================================================

--------------------------------------------------------------------------------
Retrieving and Decrypting Part Number: 1
  Encrypted Part Info:
    Encrypted Content Length: 5498123 bytes (5.24 MB)
    ETag: "..."
  ✓ Downloaded encrypted part 1
  Decrypting part...
  ✓ Successfully decrypted part 1
    Decrypted Content Length: 5492456 bytes (5.24 MB)

  Decrypted Content Preview:
  ──────────────────────────────────────────────────────────────────────────────
  ================================================================================
  PART 1 OF 3 - ENCRYPTED WITH AWS ENCRYPTION SDK
  ================================================================================
  ...
  ──────────────────────────────────────────────────────────────────────────────
```

## How It Works

### 1. Client-Side Encryption with AWS Encryption SDK

The application uses the **AWS Encryption SDK** for client-side encryption, which means:
- Data is encrypted **before** being sent to S3
- Data is decrypted **after** being retrieved from S3
- S3 only stores encrypted data (zero-knowledge encryption)

### 2. KMS Integration

The AWS Key Management Service (KMS) provides:
- **Key Management**: Secure key generation and storage
- **Access Control**: IAM-based key usage policies
- **Audit Trail**: CloudTrail logging of all key operations
- **Key Rotation**: Automatic key rotation support

### 3. Multipart Upload with Encryption

Each part is independently encrypted:
```java
1. Generate plaintext part (5MB)
2. Encrypt part with KMS using AWS Encryption SDK
3. Upload encrypted part to S3
4. Repeat for all parts
5. Complete multipart upload
```

### 4. Encryption Context

Each part includes encryption context metadata:
- `partNumber`: The part number (1, 2, 3...)
- `objectKey`: The S3 object key
- `bucketName`: The S3 bucket name

This provides:
- **Integrity verification**: Ensures the correct part is being decrypted
- **Additional security**: Prevents ciphertext from being used in wrong context
- **Audit trail**: Context is logged in CloudTrail

### 5. Part Retrieval and Decryption

```java
1. Download encrypted part from S3 by part number
2. Verify encryption context matches expected values
3. Decrypt part using KMS key via AWS Encryption SDK
4. Return plaintext data
```

## Key Benefits

### Security
✓ **Client-side encryption**: Data encrypted before leaving your application
✓ **KMS integration**: Enterprise-grade key management
✓ **Encryption context**: Additional authenticity verification
✓ **Zero-knowledge storage**: S3 never sees plaintext data

### Performance
✓ **Parallel processing**: Each part can be encrypted/uploaded independently
✓ **Efficient retrieval**: Download only the parts you need
✓ **Streaming support**: Can process parts without loading entire object

### Compliance
✓ **Audit trail**: All KMS operations logged in CloudTrail
✓ **Access control**: Fine-grained IAM permissions
✓ **Key rotation**: Support for automatic key rotation
✓ **Compliance standards**: Meets various regulatory requirements

## Customization

### Change AWS Region
Modify the `REGION` constant in `S3PartGetDemo.java`:
```java
private static final Region REGION = Region.US_WEST_2;  // Change to your preferred region
```

### Adjust Part Size or Count
Modify these constants:
```java
private static final int PART_SIZE = 5 * 1024 * 1024; // 5 MB (minimum for multipart)
private static final int NUM_PARTS = 3; // Number of parts to create
```

Note: AWS S3 requires minimum 5MB per part (except the last part).

### Use Different Encryption Algorithm
The AWS Encryption SDK supports multiple algorithms. Modify in `main()`:
```java
final AwsCrypto crypto = AwsCrypto.builder()
    .withCommitmentPolicy(CommitmentPolicy.RequireEncryptRequireDecrypt)
    .build();
```

### Custom Encryption Context
Add more metadata to encryption context in `multipartUploadWithEncryption()`:
```java
encryptionContext.put("customKey", "customValue");
encryptionContext.put("timestamp", String.valueOf(System.currentTimeMillis()));
```

## Troubleshooting

### Error: "The security token included in the request is invalid"
- Your AWS credentials are not configured correctly
- Run `aws configure` or set environment variables

### Error: "Access Denied" for KMS operations
- Your IAM user/role lacks KMS permissions
- Add the required KMS permissions listed in Prerequisites

### Error: "Access Denied" for S3 operations
- Your IAM user/role lacks S3 permissions
- Add the required S3 permissions listed in Prerequisites

### Error: "EntityTooSmall" during multipart upload
- Parts must be at least 5MB (except the last part)
- Increase `PART_SIZE` constant if needed

### Error: "Encryption context does not match"
- Encryption context at decrypt time doesn't match encryption time
- Verify part number and object metadata are correct

### Dependencies Not Downloading
- Check your internet connection
- Verify Maven is properly installed: `mvn -version`
- Try clearing Maven cache: `rm -rf ~/.m2/repository/com/amazonaws`

## AWS SDK Versions

This project uses:
- **AWS SDK for Java v2** (version 2.20.0) - For S3 and KMS operations
- **AWS Encryption SDK** (version 3.0.0) - For client-side encryption
- **Java 17+** - For modern Java features

## Security Best Practices

1. **Use separate KMS keys** for different environments (dev/prod)
2. **Enable KMS key rotation** for long-term keys
3. **Restrict KMS key access** using IAM policies
4. **Monitor KMS usage** via CloudTrail
5. **Delete test keys** after demonstrations
6. **Never commit credentials** to version control

## Additional Resources

- [AWS Encryption SDK Documentation](https://docs.aws.amazon.com/encryption-sdk/latest/developer-guide/)
- [AWS SDK for Java v2 Documentation](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/)
- [AWS KMS Developer Guide](https://docs.aws.amazon.com/kms/latest/developerguide/)
- [S3 Multipart Upload API](https://docs.aws.amazon.com/AmazonS3/latest/API/API_CreateMultipartUpload.html)
- [Encryption Context Best Practices](https://docs.aws.amazon.com/encryption-sdk/latest/developer-guide/concepts.html#encryption-context)

## License

This is a demonstration project for educational purposes.

## Support

For issues with:
- **AWS SDK**: Visit [AWS SDK for Java GitHub](https://github.com/aws/aws-sdk-java-v2)
- **AWS Encryption SDK**: Visit [AWS Encryption SDK GitHub](https://github.com/aws/aws-encryption-sdk-java)
- **AWS Services**: Contact [AWS Support](https://aws.amazon.com/support/)
