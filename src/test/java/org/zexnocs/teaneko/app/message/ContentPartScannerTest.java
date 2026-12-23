package org.zexnocs.teaneko.app.message;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.zexnocs.teaneko.app.message.content.*;
import org.zexnocs.teaneko.core.scanner.ClassScanner;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * 验证内容片段独立扫描时仍使用原注册标识，消息序列化保持平台字段。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class ContentPartScannerTest {
    @Test
    void scansBuiltInPartsWithoutRegisteringAClientAndKeepsTheWireFormat() {
        try (var context = new AnnotationConfigApplicationContext()) {
            AutoConfigurationPackages.register(context, TextTeaNekoContentPart.class.getPackageName());
            context.register(ClassScanner.class, ContentPartScanner.class);
            context.refresh();
            var scanner = context.getBean(ContentPartScanner.class);
            scanner.init();
            assertEquals("TeaNeko-", TeaNekoContent.PREFIX);
            assertSame(TextTeaNekoContentPart.class, scanner.getContentClass("TeaNeko-text"));
            assertSame(ImageTeaNekoContentPart.class, scanner.getContentClass("TeaNeko-image"));
            assertSame(AtTeaNekoContentPart.class, scanner.getContentClass("TeaNeko-at"));
            assertSame(ReplyTeaNekoContentPart.class, scanner.getContentClass("TeaNeko-reply"));
            assertSame(NodeTeaNekoContentPart.class, scanner.getContentClass("TeaNeko-node"));
            var parts = DefaultTeaNekoContentListBuilder.builder().addText("甲").addText("乙").build();
            var mapper = JsonMapper.builder().build();
            assertEquals(mapper.readTree("""
                    [{"type":"text","data":{"text":"甲乙"}}]
                    """), mapper.valueToTree(parts));
        }
    }
}
