package com.fengshen.assistant.core

import kotlinx.coroutines.flow.Flow

/**
 * 功能模块统一契约：模块之间互不依赖，只声明启用状态并实现启停。
 * 生命周期由 AssistantService 在统一协程中按启用状态调用。
 */
interface Module {
    /** 模块唯一标识，用于运行态集合和日志 */
    val id: String

    /** 设置中的启用状态，服务监听该流完成启停同步 */
    val enabled: Flow<Boolean>

    /** 在服务主线程调用，必须快速返回；耗时初始化交给模块自有协程 */
    fun onStart()

    /** 在服务主线程调用，需可重复调用并释放窗口、监听等资源 */
    fun onStop()
}
