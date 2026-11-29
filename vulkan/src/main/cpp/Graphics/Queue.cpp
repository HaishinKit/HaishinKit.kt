#include "Kernel.h"
#include "Queue.h"
#include <stdexcept>
#include <android/trace.h>
#include <cstdio>
#include <ctime>

using namespace Graphics;

int32_t Queue::GetCurrentFrame() {
    return currentFrame;
}

void Queue::SetImagesCount(Kernel &kernel, int32_t imagesCount) {
    currentFrame = 0;
    images.resize(imagesCount);
}

void Queue::SetUp(Kernel &kernel, uint32_t newQueueFamilyIndex) {
    queueFamilyIndex = newQueueFamilyIndex;
    queue = kernel.device->getQueue(newQueueFamilyIndex, 0);

    waitSemaphores.resize(DEFAULT_MAX_FRAMES);
    signalSemaphores.resize(DEFAULT_MAX_FRAMES);
    fences.resize(DEFAULT_MAX_FRAMES);
    for (auto i = 0; i < DEFAULT_MAX_FRAMES; ++i) {
        waitSemaphores[i] = kernel.device->createSemaphoreUnique({});
        signalSemaphores[i] = kernel.device->createSemaphoreUnique({});
        fences[i] = kernel.device->createFence(
                {vk::FenceCreateFlagBits::eSignaled});
    }
}

void Queue::TearDown(Kernel &kernel) {
    for (auto &fence: fences) {
        kernel.device->destroy(fence);
    }
    images.clear();
    fences.clear();
    waitSemaphores.clear();
    signalSemaphores.clear();
}

void Queue::Submit(Kernel &kernel, vk::CommandBuffer &commandBuffer) {
    auto fence = kernel.device->createFenceUnique({});
    queue.submit(vk::SubmitInfo().setCommandBuffers(commandBuffer), fence.get());
    const auto result = kernel.device->waitForFences(fence.get(), true, std::numeric_limits<uint64_t>::max());
    if (result != vk::Result::eSuccess) throw std::runtime_error("Vulkan fence wait failed: " + vk::to_string(result));
}

vk::Result
Queue::DrawFrame(Kernel &kernel, const std::function<void(uint32_t)> &lambda) {
    uint32_t nextIndex;
    vk::Result result = kernel.device->acquireNextImageKHR(
            kernel.swapChain.swapchain.get(),
            16000000,
            waitSemaphores[currentFrame].get(),
            nullptr,
            &nextIndex);

    if (result != vk::Result::eSuccess && result != vk::Result::eSuboptimalKHR) {
        return result;
    }

    result = kernel.device->waitForFences(fences[currentFrame], true,
                                 std::numeric_limits<uint64_t>::max());

    if (result != vk::Result::eSuccess) return result;

    const auto waitStageMask =
            vk::PipelineStageFlags(vk::PipelineStageFlagBits::eColorAttachmentOutput);

    if (images[nextIndex]) {
        result = kernel.device->waitForFences(images[nextIndex], true,
                                     std::numeric_limits<uint64_t>::max());
        if (result != vk::Result::eSuccess) return result;
    }
    images[nextIndex] = fences[currentFrame];


    vk::CommandBuffer commandBuffer = kernel.commandBuffer.commandBuffers[nextIndex].get();
    lambda(nextIndex);
    kernel.device->resetFences(fences[currentFrame]);

    queue.submit(
            submitInfo
                    .setWaitSemaphores(waitSemaphores[currentFrame].get())
                    .setWaitDstStageMask(waitStageMask)
                    .setCommandBuffers(commandBuffer)
                    .setSignalSemaphores(signalSemaphores[currentFrame].get()),
            fences[currentFrame]);

    vk::PresentTimeGOOGLE time(0, presentationTime);
    vk::PresentTimesInfoGOOGLE timing(1, &time);
    const bool traceInput = ATrace_isEnabled();
    timespec begin{}, end{};
    if (traceInput) clock_gettime(CLOCK_BOOTTIME, &begin);
    const auto tracePresent = [&](bool accepted) {
        if (!traceInput) return;
        clock_gettime(CLOCK_BOOTTIME, &end);
        char name[128];
        const auto beginNs = int64_t(begin.tv_sec) * 1000000000 + begin.tv_nsec;
        const auto endNs = int64_t(end.tv_sec) * 1000000000 + end.tv_nsec;
        std::snprintf(name, sizeof(name), "HK.Input.VK:%lld:%lld:%lld:%d",
                      static_cast<long long>(presentationTime), static_cast<long long>(beginNs),
                      static_cast<long long>(endNs), accepted);
        ATrace_beginSection(name);
        ATrace_endSection();
    };
    try {
        result = queue.presentKHR(
                presentInfo
                        .setPNext(&timing)
                        .setSwapchains(kernel.swapChain.swapchain.get())
                        .setImageIndices(nextIndex)
                        .setWaitSemaphores(signalSemaphores[currentFrame].get())
                        .setPResults(&result)
        );
    } catch (...) {
        tracePresent(false);
        throw;
    }
    tracePresent(result == vk::Result::eSuccess || result == vk::Result::eSuboptimalKHR);

    currentFrame = (currentFrame + 1) % DEFAULT_MAX_FRAMES;

    return result;
}
