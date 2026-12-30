package io.github.christiancg.mpp.client.files;

public record DirectoryUploadOptions(boolean deleteExtra) {
    public static DirectoryUploadOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private boolean deleteExtra;

        private Builder() {
        }

        public Builder deleteExtra(boolean deleteExtra) {
            this.deleteExtra = deleteExtra;
            return this;
        }

        public DirectoryUploadOptions build() {
            return new DirectoryUploadOptions(deleteExtra);
        }
    }
}
