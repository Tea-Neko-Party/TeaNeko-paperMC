package org.zexnocs.teaneko.app.command;

import org.springframework.beans.factory.annotation.Autowired;
import org.zexnocs.teaneko.app.inbound.TeaNekoMessageReceiveEvent;
import org.zexnocs.teaneko.core.command.interfaces.ICommandDispatcher;
import org.zexnocs.teaneko.core.event.core.EventHandler;
import org.zexnocs.teaneko.core.event.core.EventListener;

/**
 * 将收到的消息交给指令转换器和分派器。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.9
 * @version MC-1.0.0
 */
@EventListener
public class TeaNekoCommandReceiver {
    private final TeaNekoCommandConverter converter;
    private final ICommandDispatcher dispatcher;
    private final TeaNekoCommandErrorHandler errorHandler;
    private final TeaNekoHelpSubCommandHandler helpHandler;

    @Autowired
    public TeaNekoCommandReceiver(TeaNekoCommandConverter converter, ICommandDispatcher dispatcher,
                                  TeaNekoCommandErrorHandler errorHandler, TeaNekoHelpSubCommandHandler helpHandler) {
        this.converter = converter;
        this.dispatcher = dispatcher;
        this.errorHandler = errorHandler;
        this.helpHandler = helpHandler;
    }

    /**
     * @param event 客户端投递的收件事件
     */
    @EventHandler(priority = Integer.MIN_VALUE)
    public void handle(TeaNekoMessageReceiveEvent<?> event) {
        var command = converter.parse(event.getData());
        if (command != null) {
            dispatcher.dispatch(command, errorHandler, helpHandler);
        }
    }
}
