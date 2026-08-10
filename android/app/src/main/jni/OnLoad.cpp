#include <DefaultComponentsRegistry.h>
#include <DefaultTurboModuleManagerDelegate.h>
#include <fbjni/fbjni.h>
#include <react/renderer/componentregistry/ComponentRegistry.h>
#include <react/renderer/core/ComponentDescriptor.h>
#include <rncore.h>

namespace facebook {
namespace react {

void registerComponents(
    std::shared_ptr<const ComponentDescriptorProviderRegistry> registry) {
  // Custom components registration
}

std::shared_ptr<TurboModule> getTurboModule(
    const std::string &name,
    const std::shared_ptr<CallInvoker> &jsInvoker) {
  // Custom TurboModules registration
  return nullptr;
}

} // namespace react
} // namespace facebook

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
  return facebook::react::initialize(vm, facebook::react::registerComponents, facebook::react::getTurboModule);
}
