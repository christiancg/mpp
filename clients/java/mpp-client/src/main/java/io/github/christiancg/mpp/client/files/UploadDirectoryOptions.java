package io.github.christiancg.mpp.client.files;

public record UploadDirectoryOptions(boolean deleteExtra) {
    public static UploadDirectoryOptions defaults() {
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

        public UploadDirectoryOptions build() {
            return new UploadDirectoryOptions(deleteExtra);
        }
    }
}
