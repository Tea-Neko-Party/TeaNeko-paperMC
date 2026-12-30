package org.zexnocs.teaneko.mc.feature.workshop.planter;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 分别登记三种可独立放置和拆回的实物，避免物品与配方声明反向依赖生产服务。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.13.0
 * @version MC-1.13.0
 */
@Configuration(proxyBeanMethods = false)
class PlanterBlocks {
    @Bean
    PlanterBlock basicPlanterBlock(PlanterBlock.Assembly services) {
        return new PlanterBlock(services, PlanterContent.PLANTER, PlanterContent.PLANTER_MODEL);
    }

    @Bean
    PlanterBlock poweredPlanterBlock(PlanterBlock.Assembly services) {
        return new PlanterBlock(services, PlanterContent.POWERED, PlanterContent.POWERED_MODEL);
    }

    @Bean
    PlanterBlock autoPlanterBlock(PlanterBlock.Assembly services) {
        return new PlanterBlock(services, PlanterContent.AUTO, PlanterContent.AUTO_MODEL);
    }
}
