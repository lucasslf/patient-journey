variable "project" {
  type = string
}

variable "environment" {
  type = string
}

variable "documents_cors_allowed_origins" {
  description = "Exact HTTPS browser origins allowed to use presigned document URLs. Empty disables bucket CORS."
  type        = list(string)
  default     = []

  validation {
    condition = alltrue([
      for origin in var.documents_cors_allowed_origins :
      can(regex("^https://[A-Za-z0-9.-]+(:[0-9]+)?$", origin))
    ])
    error_message = "Each documents CORS origin must be an exact https://host[:port] origin without wildcard or path."
  }
}
