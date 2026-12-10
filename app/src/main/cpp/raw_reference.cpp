#include <jni.h>
#include "libraw/libraw.h"
#include <algorithm>
#include <cstdint>
#include <memory>
#include <vector>

namespace {
constexpr unsigned max_dimension = 1200;
void fail(JNIEnv* env, const char* message) {
    env->ThrowNew(env->FindClass("java/io/IOException"), message);
}
}

extern "C" JNIEXPORT jintArray JNICALL
Java_app_a7c2_looks_ReferenceImages_decodeRaw(JNIEnv* env, jclass, jstring filename) {
    const char* path = env->GetStringUTFChars(filename, nullptr);
    if (!path) return nullptr;
    try {
        LibRaw raw;
        int code = raw.open_file(path);
        env->ReleaseStringUTFChars(filename, path);
        path = nullptr;
        if (code != LIBRAW_SUCCESS) {
            fail(env, LibRaw::strerror(code));
            return nullptr;
        }
        if (static_cast<uint64_t>(raw.imgdata.sizes.raw_width) * raw.imgdata.sizes.raw_height > 120000000u) {
            fail(env, "RAW dimensions exceed the preview limit");
            return nullptr;
        }
        raw.imgdata.params.half_size = 1;
        raw.imgdata.params.use_camera_wb = 1;
        raw.imgdata.params.output_bps = 8;
        raw.imgdata.params.output_color = 1;
        code = raw.unpack();
        if (code == LIBRAW_SUCCESS) code = raw.dcraw_process();
        if (code != LIBRAW_SUCCESS) {
            fail(env, LibRaw::strerror(code));
            return nullptr;
        }
        std::unique_ptr<libraw_processed_image_t, decltype(&LibRaw::dcraw_clear_mem)> image(
            raw.dcraw_make_mem_image(&code), LibRaw::dcraw_clear_mem);
        if (!image || image->type != LIBRAW_IMAGE_BITMAP || image->bits != 8 ||
                image->colors != 3 || !image->width || !image->height ||
                image->data_size < 3ull * image->width * image->height) {
            fail(env, "Unsupported RAW preview output");
            return nullptr;
        }
        const unsigned input_width = image->width, input_height = image->height;
        const double scale = std::min(1.0, static_cast<double>(max_dimension) / std::max(input_width, input_height));
        const unsigned width = std::max(1u, static_cast<unsigned>(input_width * scale));
        const unsigned height = std::max(1u, static_cast<unsigned>(input_height * scale));
        std::vector<jint> pixels(2ull + width * height);
        pixels[0] = width;
        pixels[1] = height;
        for (unsigned y = 0; y < height; ++y) for (unsigned x = 0; x < width; ++x) {
            const unsigned left = x * input_width / width, top = y * input_height / height;
            const unsigned right = (x + 1) * input_width / width, bottom = (y + 1) * input_height / height;
            unsigned sum[3] = {};
            for (unsigned row = top; row < bottom; ++row) for (unsigned col = left; col < right; ++col) {
                const auto* pixel = image->data + (row * input_width + col) * 3;
                for (int c = 0; c < 3; ++c) sum[c] += pixel[c];
            }
            const unsigned count = (right-left)*(bottom-top);
            const uint32_t color = 0xff000000u | (sum[0]/count << 16) | (sum[1]/count << 8) | sum[2]/count;
            pixels[2 + y*width + x] = static_cast<jint>(color);
        }
        jintArray output = env->NewIntArray(static_cast<jsize>(pixels.size()));
        if (output) env->SetIntArrayRegion(output, 0, static_cast<jsize>(pixels.size()), pixels.data());
        return output;
    } catch (...) {
        if (path) env->ReleaseStringUTFChars(filename, path);
        if (!env->ExceptionCheck()) fail(env, "Unable to decode RAW");
        return nullptr;
    }
}
