package com.psy.xinyuzhihu.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 预警状态机的纯函数测试。
 *
 * <p>这组用例的存在理由：{@code InterventionController#close} 的注释承诺"高危不能从 pending
 * 直接结案"，而这句话此前**没有任何测试守门**。状态机是纯函数，改坏它不会报编译错，
 * 只会在线上表现为"危机工单被一键归档"——那是闭环断在最需要留痕的地方。
 */
class AlertFlowTest {

    @Nested
    @DisplayName("下一个状态")
    class NextStatuses {

        @Test
        void pendingOnlyGoesToFollowing() {
            assertEquals(List.of(AlertFlow.FOLLOWING), AlertFlow.nextStatusesOf(AlertFlow.PENDING));
        }

        @Test
        void followingCanReferOrClose() {
            assertEquals(List.of(AlertFlow.REFERRED, AlertFlow.CLOSED),
                    AlertFlow.nextStatusesOf(AlertFlow.FOLLOWING));
        }

        @Test
        void referredCanOnlyClose() {
            assertEquals(List.of(AlertFlow.CLOSED), AlertFlow.nextStatusesOf(AlertFlow.REFERRED));
        }

        @Test
        void closedIsTerminal() {
            assertTrue(AlertFlow.nextStatusesOf(AlertFlow.CLOSED).isEmpty());
        }
    }

    @Nested
    @DisplayName("写干预记录后的流转")
    class AfterLog {

        @Test
        void firstLogAlwaysMovesToFollowing() {
            for (String type : List.of(AlertFlow.TALK, AlertFlow.FAMILY,
                    AlertFlow.REFERRAL, AlertFlow.FOLLOWUP)) {
                assertEquals(AlertFlow.FOLLOWING, AlertFlow.afterLog(AlertFlow.PENDING, type),
                        type + " 从 pending 出发都该进入 following");
            }
        }

        @Test
        void onlyReferralAdvancesFromFollowing() {
            assertEquals(AlertFlow.REFERRED, AlertFlow.afterLog(AlertFlow.FOLLOWING, AlertFlow.REFERRAL));
            assertEquals(AlertFlow.FOLLOWING, AlertFlow.afterLog(AlertFlow.FOLLOWING, AlertFlow.TALK));
            assertEquals(AlertFlow.FOLLOWING, AlertFlow.afterLog(AlertFlow.FOLLOWING, AlertFlow.FAMILY));
            assertEquals(AlertFlow.FOLLOWING, AlertFlow.afterLog(AlertFlow.FOLLOWING, AlertFlow.FOLLOWUP));
        }

        @Test
        void closedStaysClosed() {
            assertEquals(AlertFlow.CLOSED, AlertFlow.afterLog(AlertFlow.CLOSED, AlertFlow.TALK));
        }
    }

    @Nested
    @DisplayName("结案闸门")
    class CloseGuard {

        @Test
        void highRiskCannotCloseWhilePending() {
            assertFalse(AlertFlow.canClose(AlertFlow.PENDING, "HIGH"));
            assertFalse(AlertFlow.canClose(AlertFlow.PENDING, "CRISIS"));
        }

        @Test
        void lowRiskCanCloseWhilePending() {
            assertTrue(AlertFlow.canClose(AlertFlow.PENDING, "LOW"));
            assertTrue(AlertFlow.canClose(AlertFlow.PENDING, "MEDIUM"));
            assertTrue(AlertFlow.canClose(AlertFlow.PENDING, "NONE"));
        }

        @Test
        void highRiskCanCloseAfterFirstContact() {
            // "已经接触过"这个前提成立后，高危单随时可以归档
            assertTrue(AlertFlow.canClose(AlertFlow.FOLLOWING, "CRISIS"));
            assertTrue(AlertFlow.canClose(AlertFlow.REFERRED, "CRISIS"));
        }

        @Test
        void closedCannotCloseAgain() {
            assertFalse(AlertFlow.canClose(AlertFlow.CLOSED, "LOW"));
            assertFalse(AlertFlow.canClose(AlertFlow.CLOSED, "CRISIS"));
        }

        @Test
        void unknownRiskLevelFailsOpen() {
            // 库里出现枚举外的脏值时宁可放行，也不要让工单永久锁死
            assertTrue(AlertFlow.canClose(AlertFlow.PENDING, "WEIRD"));
            assertTrue(AlertFlow.canClose(AlertFlow.PENDING, null));
        }

        @Test
        void rejectionReasonsAreReadable() {
            assertEquals("工单已结案，无法重复归档",
                    AlertFlow.closeRejectionReason(AlertFlow.CLOSED, "LOW"));
            assertEquals("高危工单必须先填写干预记录后才能结案，不允许直接归档",
                    AlertFlow.closeRejectionReason(AlertFlow.PENDING, "CRISIS"));
            assertEquals("当前状态不允许结案",
                    AlertFlow.closeRejectionReason(AlertFlow.PENDING, "LOW"));
        }
    }

    @Nested
    @DisplayName("记录类型校验")
    class LogTypes {

        @Test
        void knownTypesAccepted() {
            for (String type : List.of(AlertFlow.TALK, AlertFlow.FAMILY,
                    AlertFlow.REFERRAL, AlertFlow.FOLLOWUP)) {
                assertTrue(AlertFlow.isLogType(type), type);
            }
        }

        @Test
        void unknownOrNullRejected() {
            assertFalse(AlertFlow.isLogType("HANDLE"));
            assertFalse(AlertFlow.isLogType(""));
            assertFalse(AlertFlow.isLogType(null));
        }
    }
}