# CloudFront — ponto de entrada público do piloto.
#   /            -> app do paciente (PWA, export estático no S3 via OAC)
#   /medico/*    -> web do médico (Next.js SSR no ALB; basePath /medico)
#   /api/*       -> API REST no ALB (sem cache)
#   /medico/_next/static/* -> assets estáticos do Next.js (com cache)
#
# TODO (antes do piloto): domínio próprio + certificado ACM (us-east-1 para
# CloudFront) e trocar viewer_certificate. Sem domínio, vale o certificado
# padrão do CloudFront. A origem ALB é HTTP por enquanto; vira HTTPS junto
# com o certificado — ver docs/deploy.md.

resource "aws_cloudfront_origin_access_control" "pwa" {
  name                              = "${var.project}-${var.environment}-pwa-oac"
  description                       = "OAC do bucket do app do paciente."
  origin_access_control_origin_type = "s3"
  signing_behavior                  = "always"
  signing_protocol                  = "sigv4"
}

locals {
  # AWS managed cache policy "CachingDisabled" (TTL 0/0/0, nothing in the
  # cache key). Referenced by ID so plan/apply needs no extra lookup.
  caching_disabled_policy_id = "4135ea2d-6df8-44a3-9df3-4b5a84be39ad"
}

# /api/* origin request policy. CloudFront-Viewer-Address is a header
# CloudFront itself adds; AWS rejects it in the legacy forwarded_values
# header whitelist (staging deploy failed 2026-12-08 with
# InvalidArgument after ECS services had already been destroyed by the
# same apply). It is only accepted via an origin request policy with
# header_behavior = allViewerAndWhitelistCloudFront, which forwards all
# viewer headers (Authorization, Origin, Referer, X-Session-App, ...)
# plus the whitelisted CloudFront header. Cookies and query strings all
# forward, matching the previous legacy behavior.
resource "aws_cloudfront_origin_request_policy" "api" {
  name    = "${var.project}-${var.environment}-api"
  comment = "API: all viewer headers/cookies/query + CloudFront-Viewer-Address for the hashed auth-limiter IP bucket."

  headers_config {
    header_behavior = "allViewerAndWhitelistCloudFront"
    headers {
      items = ["CloudFront-Viewer-Address"]
    }
  }

  cookies_config {
    cookie_behavior = "all"
  }

  query_strings_config {
    query_string_behavior = "all"
  }
}

resource "aws_cloudfront_response_headers_policy" "hsts" {
  name = "${var.project}-${var.environment}-hsts"

  security_headers_config {
    strict_transport_security {
      access_control_max_age_sec = 63072000
      include_subdomains         = true
      preload                    = true
      override                   = true
    }
  }
}

resource "aws_cloudfront_distribution" "main" {
  enabled             = true
  comment             = "${var.project} ${var.environment}"
  price_class         = "PriceClass_200" # Inclui edge na América do Sul.
  default_root_object = "index.html"

  origin {
    domain_name              = var.pwa_bucket_domain_name
    origin_id                = "pwa-s3"
    origin_access_control_id = aws_cloudfront_origin_access_control.pwa.id
  }

  origin {
    domain_name = var.alb_dns_name
    origin_id   = "alb"

    dynamic "custom_header" {
      for_each = nonsensitive(var.origin_verify_secret) != "" ? toset(["enabled"]) : toset([])
      content {
        name  = "X-Origin-Verify"
        value = var.origin_verify_secret
      }
    }

    custom_origin_config {
      http_port              = 80
      https_port             = 443
      origin_protocol_policy = "http-only" # TODO: https-only com ACM (ver acima).
      origin_ssl_protocols   = ["TLSv1.2"]
    }
  }

  default_cache_behavior {
    target_origin_id       = "pwa-s3"
    viewer_protocol_policy = "redirect-to-https"
    allowed_methods        = ["GET", "HEAD"]
    cached_methods         = ["GET", "HEAD"]
    compress               = true

    forwarded_values {
      query_string = false
      cookies { forward = "none" }
    }

    response_headers_policy_id = aws_cloudfront_response_headers_policy.hsts.id
  }

  ordered_cache_behavior {
    path_pattern           = "/api/*"
    target_origin_id       = "alb"
    viewer_protocol_policy = "redirect-to-https"
    allowed_methods        = ["DELETE", "GET", "HEAD", "OPTIONS", "PATCH", "POST", "PUT"]
    cached_methods         = ["GET", "HEAD"]
    compress               = true

    # No cache (managed CachingDisabled) + origin request policy above.
    # Do NOT reintroduce forwarded_values here: CloudFront-* headers are
    # rejected there by AWS (see policy comment).
    cache_policy_id          = local.caching_disabled_policy_id
    origin_request_policy_id = aws_cloudfront_origin_request_policy.api.id

    response_headers_policy_id = aws_cloudfront_response_headers_policy.hsts.id
  }

  ordered_cache_behavior {
    path_pattern           = "/medico/_next/static/*"
    target_origin_id       = "alb"
    viewer_protocol_policy = "redirect-to-https"
    allowed_methods        = ["GET", "HEAD"]
    cached_methods         = ["GET", "HEAD"]
    compress               = true

    forwarded_values {
      query_string = false
      cookies { forward = "none" }
    }

    min_ttl     = 0
    default_ttl = 86400
    max_ttl     = 31536000

    response_headers_policy_id = aws_cloudfront_response_headers_policy.hsts.id
  }

  ordered_cache_behavior {
    path_pattern           = "/medico/*"
    target_origin_id       = "alb"
    viewer_protocol_policy = "redirect-to-https"
    allowed_methods        = ["DELETE", "GET", "HEAD", "OPTIONS", "PATCH", "POST", "PUT"]
    cached_methods         = ["GET", "HEAD"]
    compress               = true

    forwarded_values {
      query_string = true
      cookies { forward = "all" }
    }

    min_ttl     = 0
    default_ttl = 0
    max_ttl     = 0

    response_headers_policy_id = aws_cloudfront_response_headers_policy.hsts.id
  }

  restrictions {
    geo_restriction {
      restriction_type = "none"
    }
  }

  viewer_certificate {
    cloudfront_default_certificate = true # TODO: certificado ACM + domínio.
  }
}

# Permite que só esta distribuição leia o bucket do PWA.
resource "aws_s3_bucket_policy" "pwa" {
  bucket = var.pwa_bucket_id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Sid       = "AllowCloudFrontOAC"
      Effect    = "Allow"
      Principal = { Service = "cloudfront.amazonaws.com" }
      Action    = "s3:GetObject"
      Resource  = "${var.pwa_bucket_arn}/*"
      Condition = {
        StringEquals = {
          "AWS:SourceArn" = aws_cloudfront_distribution.main.arn
        }
      }
    }]
  })
}
