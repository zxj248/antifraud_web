package org.myitcode.antifraud_web.util;

import com.google.zxing.*;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * 二维码识别工具类
 * 用于将 MultipartFile 转换为文本内容
 */
public class QRCodeUtil {

    /**
     * 从 MultipartFile 中读取二维码内容
     *
     * @param file 前端上传的图片文件（包含二维码）
     * @return 识别出的文本内容，如果识别失败返回 null
     */
    public static String readQRCode(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return null;
        }

        try {
            // 1. 将 MultipartFile 转换为 BufferedImage
            BufferedImage bufferedImage = ImageIO.read(file.getInputStream());

            if (bufferedImage == null) {
                return null;
            }

            // 2. 构建灰度源
            LuminanceSource source = new BufferedImageLuminanceSource(bufferedImage);
            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));

            // 3. 设置解码参数（可选：支持中文编码）
            Map<DecodeHintType, Object> hints = new HashMap<>();
            hints.put(DecodeHintType.CHARACTER_SET, "UTF-8");
            // 如果二维码可能有旋转，可以开启此选项
            hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);

            // 4. 执行解码
            Result result = new MultiFormatReader().decode(bitmap, hints);

            // 5. 返回文本内容
            return result.getText();

        } catch (IOException | NotFoundException e) {
            // 如果是文件格式不支持（比如传了非图片文件）或找不到码，捕获异常并返回 null
            // 建议在这里加一句日志：log.warn("二维码识别失败: {}", e.getMessage());
            return null;
        }
    }
}