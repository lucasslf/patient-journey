variable "project" {
  type = string
}

variable "environment" {
  type = string
}

variable "documents_cors_allowed_origins" {
  description = "Origens do navegador permitidas no CORS do bucket de documentos."
  type        = list(string)
  default     = ["*"]
}
