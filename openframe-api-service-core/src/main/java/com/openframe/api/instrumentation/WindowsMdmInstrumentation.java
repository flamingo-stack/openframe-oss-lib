package com.openframe.api.instrumentation;

import com.openframe.core.exception.BadRequestException;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import graphql.execution.instrumentation.InstrumentationState;
import graphql.execution.instrumentation.SimplePerformantInstrumentation;
import graphql.execution.instrumentation.parameters.InstrumentationFieldFetchParameters;
import graphql.language.Node;
import graphql.language.SourceLocation;
import graphql.schema.DataFetcher;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.GraphQLArgument;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLInputObjectField;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLInputType;
import graphql.schema.GraphQLList;
import graphql.schema.GraphQLOutputType;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLType;
import graphql.schema.GraphQLTypeUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class WindowsMdmInstrumentation extends SimplePerformantInstrumentation {

    public static final String DISABLED_MESSAGE = "Windows MDM is disabled";
    static final String MDM_SCHEMA = "mdm.graphqls";
    private static final DataFetcher<Object> REJECTED = environment -> {
        throw new BadRequestException(DISABLED_MESSAGE);
    };

    private final WindowsMdmProfilesFlag windowsMdm;

    @Override
    public DataFetcher<?> instrumentDataFetcher(DataFetcher<?> dataFetcher,
                                                InstrumentationFieldFetchParameters parameters,
                                                InstrumentationState state) {
        if (windowsMdm.isEnabled()) {
            return dataFetcher;
        }
        DataFetchingEnvironment environment = parameters.getEnvironment();
        GraphQLFieldDefinition field = environment.getFieldDefinition();
        Node<?> definition = field.getDefinition();
        if (declaredByMdmSchema(definition)) {
            return WindowsMdmInstrumentation::unavailable;
        }
        List<GraphQLArgument> arguments = field.getArguments();
        Map<String, Object> values = environment.getArguments();
        if (setsMdmInput(arguments, values)) {
            return REJECTED;
        }
        return dataFetcher;
    }

    private static Object unavailable(DataFetchingEnvironment environment) {
        if (isRootOperation(environment)) {
            throw new BadRequestException(DISABLED_MESSAGE);
        }
        GraphQLOutputType type = environment.getFieldType();
        GraphQLType unwrapped = GraphQLTypeUtil.unwrapNonNull(type);
        if (unwrapped instanceof GraphQLList) {
            return List.of();
        }
        if (GraphQLTypeUtil.isNullable(type)) {
            return null;
        }
        throw new BadRequestException(DISABLED_MESSAGE);
    }

    private static boolean isRootOperation(DataFetchingEnvironment environment) {
        GraphQLSchema schema = environment.getGraphQLSchema();
        GraphQLType parent = environment.getParentType();
        return parent == schema.getQueryType() || parent == schema.getMutationType()
                || parent == schema.getSubscriptionType();
    }

    private static boolean setsMdmInput(List<GraphQLArgument> arguments, Map<String, Object> values) {
        for (GraphQLArgument argument : arguments) {
            String name = argument.getName();
            Object value = values.get(name);
            GraphQLInputType type = argument.getType();
            if (setsMdmInput(type, value)) {
                return true;
            }
        }
        return false;
    }

    private static boolean setsMdmInput(GraphQLInputType type, Object value) {
        if (!isSet(value)) {
            return false;
        }
        GraphQLType unwrapped = GraphQLTypeUtil.unwrapNonNull(type);
        if (unwrapped instanceof GraphQLList list && value instanceof Collection<?> items) {
            GraphQLInputType itemType = (GraphQLInputType) list.getWrappedType();
            return items.stream().anyMatch(item -> setsMdmInput(itemType, item));
        }
        if (unwrapped instanceof GraphQLInputObjectType object && value instanceof Map<?, ?> fields) {
            return object.getFieldDefinitions().stream().anyMatch(field -> setsMdmField(field, fields));
        }
        return false;
    }

    private static boolean setsMdmField(GraphQLInputObjectField field, Map<?, ?> fields) {
        String name = field.getName();
        Object value = fields.get(name);
        if (!isSet(value)) {
            return false;
        }
        Node<?> definition = field.getDefinition();
        GraphQLInputType type = field.getType();
        return declaredByMdmSchema(definition) || setsMdmInput(type, value);
    }

    private static boolean isSet(Object value) {
        if (value instanceof Collection<?> items) {
            return !items.isEmpty();
        }
        return value != null;
    }

    private static boolean declaredByMdmSchema(Node<?> definition) {
        if (definition == null) {
            return false;
        }
        SourceLocation location = definition.getSourceLocation();
        if (location == null) {
            return false;
        }
        String source = location.getSourceName();
        return MDM_SCHEMA.equals(source);
    }
}
