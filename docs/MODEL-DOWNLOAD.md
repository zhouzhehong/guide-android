# Model package download

Guide downloads the official MNN-converted Qwen3.5-4B package from ModelScope:
- Repository: https://modelscope.cn/models/taobao-mnn/Qwen3.5-4B-MNN
- Repository ID: taobao-mnn/Qwen3.5-4B-MNN
- Revision: master

The full package is approximately 2.85 GB and includes language and vision graphs/weights, tokenizer and configuration. The installer skips README.md and .gitattributes, downloads all other regular files, checks exact sizes and validates SHA-256 values when repository metadata provides them. Interrupted .part files are retained for HTTP Range resume.

Files are stored under the app's private internal files directory. No broad storage permission is requested. The current download runs while the model dialog remains open; foreground-service / WorkManager support is a later reliability step.

Downloading the model package does not activate inference. The MNN native runtime must still be linked and validated before chat can use the model.
