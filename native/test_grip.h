// Test both same-time pose queries and the original, unmodified fallback.
static void test_grip(void) {
    void *lib = dlopen("libopenxr_loader.so", RTLD_NOW | RTLD_LOCAL);
    assert(lib);
    TestGrip *(*mock)(void) = (TestGrip *(*)(void))dlsym(lib, "mock_grip");
    assert(mock);
    TestGrip *m = mock();
    *m = (TestGrip){ .active = XR_TRUE, .flags = 15, .velocity = 3, .offset = {0.02f,-0.04f,0.03f} };
    XrActionSet set = (XrActionSet)9;
    XrPath hands[2] = {21, 22};
    XrActionCreateInfo ai = { .type = XR_TYPE_ACTION_CREATE_INFO, .actionName = "hand_pose",
        .actionType = XR_ACTION_TYPE_POSE_INPUT, .countSubactionPaths = 2, .subactionPaths = hands,
        .localizedActionName = "Hand Pose" };
    XrAction action;
    ai.actionType = XR_ACTION_TYPE_BOOLEAN_INPUT;
    assert(xrCreateAction(set, &ai, &action) == XR_SUCCESS && m->actions == 0);
    ai.actionType = XR_ACTION_TYPE_POSE_INPUT;
    m->action = XR_ERROR_LIMIT_REACHED;
    assert(xrCreateAction(set, &ai, &action) == XR_SUCCESS && action == (XrAction)42);
    assert(xrDestroyAction(action) == XR_SUCCESS && m->drops == 0);
    m->action = XR_SUCCESS;
    assert(xrCreateAction(set, &ai, &action) == XR_SUCCESS && action == (XrAction)42);
    assert(!strcmp(ai.actionName,"hand_pose") && !strcmp(ai.localizedActionName,"Hand Pose"));
    XrActionSuggestedBinding items[2] = {{action,18},{action,16}};
    XrInteractionProfileSuggestedBinding suggestion = { .type = XR_TYPE_INTERACTION_PROFILE_SUGGESTED_BINDING,
        .next = (void *)2, .interactionProfile = 1, .suggestedBindings = items, .countSuggestedBindings = 2 };
    XrInstance instance = (XrInstance)1;
    XrSession session;
    XrSessionCreateInfo ci = { .type = XR_TYPE_SESSION_CREATE_INFO, .systemId = 2 };
    assert(xrCreateSession(instance, &ci, &session) == XR_SUCCESS);
    XrActionSpaceCreateInfo info = { .type = XR_TYPE_ACTION_SPACE_CREATE_INFO,
        .action = action, .poseInActionSpace.orientation.w = 1, .subactionPath = hands[0] };
    XrSpace h[2], base = (XrSpace)7;
    m->reject_binding = XR_TRUE;
    assert(xrSuggestInteractionProfileBindings(instance, &suggestion) == XR_SUCCESS);
    assert(m->bind_calls == 2 && m->binds == 0);
    assert(xrCreateActionSpace(session, &info, &h[0]) == XR_SUCCESS && m->spaces == 0);
    assert(xrDestroySpace(h[0]) == XR_SUCCESS);
    m->reject_binding = XR_FALSE;
    for (unsigned i = 1; i <= 3; ++i) {
        suggestion.interactionProfile = i;
        assert(xrSuggestInteractionProfileBindings(instance, &suggestion) == XR_SUCCESS);
        assert(suggestion.countSuggestedBindings == 2 && suggestion.suggestedBindings == items);
        assert(items[0].binding == 18 && items[1].binding == 16 && m->binds == i);
    }
    m->space = XR_ERROR_RUNTIME_FAILURE;
    assert(xrCreateActionSpace(session, &info, &h[0]) == XR_SUCCESS);
    assert(xrDestroySpace(h[0]) == XR_SUCCESS && m->drops == 0);
    m->space = XR_SUCCESS;
    for (unsigned i = 0; i < 2; ++i) {
        info.subactionPath = hands[i];
        assert(xrCreateActionSpace(session, &info, &h[i]) == XR_SUCCESS);
        assert(info.action == action && (uintptr_t)h[i] == 50+i);
    }
    XrSpaceVelocity velocity = { .type = XR_TYPE_SPACE_VELOCITY };
    XrSpaceLocation loc = { .type = XR_TYPE_SPACE_LOCATION, .next = &velocity };
#define LOCATE(space) assert(xrLocateSpace(space, base, 1234567, &loc) == XR_SUCCESS)
    for (int i = 0; i < 2; ++i) {
        for (int j = 0; j < 122; ++j) LOCATE(h[i]);
        close_to(loc.pose.position.x, (i ? 1.f : -1.f) + .02f);
        close_to(loc.pose.position.y, .96f);
        close_to(loc.pose.position.z, -.97f);
        assert(loc.locationFlags == 15 && loc.pose.orientation.w == 1 && loc.pose.orientation.y == 0);
        assert(loc.next == &velocity && velocity.velocityFlags == 3);
        assert(velocity.linearVelocity.y == 2 && velocity.angularVelocity.y == 3);
    }
    assert(m->queries == 244 && m->time == 1234567 && m->base == base);
    LOCATE((XrSpace)70); assert(m->queries == 244);
    assert(xrLocateSpace(h[0],base,-1,&loc) == XR_ERROR_TIME_INVALID && m->queries == 244);
    m->velocity = 2;
    LOCATE(h[1]); assert(velocity.velocityFlags == 2 && velocity.angularVelocity.y == 3);
    m->flags = XR_SPACE_LOCATION_POSITION_VALID_BIT;
    LOCATE(h[0]); assert(loc.pose.position.y == 1 && velocity.linearVelocity.y == 1);
    m->flags = 15; m->offset.z = NAN;
    LOCATE(h[0]); assert(loc.pose.position.z == -1);
    m->offset.z = 0; m->locate = XR_ERROR_TIME_INVALID;
    LOCATE(h[1]); assert(loc.pose.position.y == 1 && velocity.velocityFlags == 3);
    m->locate = XR_SUCCESS; loc.next = NULL; LOCATE(h[0]); close_to(loc.pose.position.y, .96f);
    assert(xrDestroySpace(h[0]) == XR_SUCCESS && m->drops == 1);
    LOCATE(h[0]); assert(loc.pose.position.y == 1);
    LOCATE(h[1]); close_to(loc.pose.position.y, .96f);
    assert(xrDestroySession(session) == XR_SUCCESS);
    assert(xrCreateSession(instance, &ci, &session) == XR_SUCCESS);
    LOCATE(h[1]); assert(loc.pose.position.y == 1);
    assert(xrCreateActionSpace(session, &info, &h[1]) == XR_SUCCESS);
    LOCATE(h[1]); close_to(loc.pose.position.y, .96f);
    assert(xrDestroySpace(h[1]) == XR_SUCCESS && m->drops == 2);
    assert(xrDestroyAction(action) == XR_SUCCESS && m->drops == 3);
    assert(xrDestroyActionSet(set) == XR_SUCCESS && xrDestroySession(session) == XR_SUCCESS);
    m->active = XR_FALSE;
    dlclose(lib);
    puts("PASS Touch grip position, aim orientation, velocity, two hands, fallback and session renewal");
#undef LOCATE
}
