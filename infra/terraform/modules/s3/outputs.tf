output "documents_bucket_name" {
  value = aws_s3_bucket.buckets["documents"].id
}

output "documents_bucket_arn" {
  value = aws_s3_bucket.buckets["documents"].arn
}

output "reports_bucket_name" {
  value = aws_s3_bucket.buckets["reports"].id
}

output "reports_bucket_arn" {
  value = aws_s3_bucket.buckets["reports"].arn
}

output "pwa_bucket_id" {
  value = aws_s3_bucket.buckets["pwa"].id
}

output "pwa_bucket_arn" {
  value = aws_s3_bucket.buckets["pwa"].arn
}

output "pwa_bucket_regional_domain_name" {
  value = aws_s3_bucket.buckets["pwa"].bucket_regional_domain_name
}
