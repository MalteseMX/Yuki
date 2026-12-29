import { formatApprovalArguments } from '@yuki/core/formatters';
import { useState } from 'react';
import { ActivityIndicator, Platform, ScrollView, StyleSheet, View } from 'react-native';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { BentoCard } from '@/components/glass/bento-card';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { useAppTranslation } from '@/lib/i18n/provider';
import type { ToolApproval } from '@/lib/types/api';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii } from '@/theme/tokens';

const INNER_RADIUS = concentric(Radii.card, 14);

interface ApprovalCardProps {
  approval: ToolApproval;
  onDecide: (decision: 'approved' | 'rejected') => Promise<void>;
}

export function ApprovalCard({ approval, onDecide }: ApprovalCardProps) {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();
  const [busy, setBusy] = useState<'approved' | 'rejected' | null>(null);

  const run = async (decision: 'approved' | 'rejected') => {
    if (busy) return;
    setBusy(decision);
    try {
      await onDecide(decision);
    } finally {
      setBusy(null);
    }
  };

  const summaryText = approval.userSummary || approval.summary || approval.reason;
  const formattedArgs = formatApprovalArguments(approval);

  return (
    <BentoCard padding={14} radius={Radii.card} style={styles.card}>
      <View style={styles.header}>
        <View
          style={[
            styles.iconWrap,
            { backgroundColor: palette.warningSoft, borderRadius: INNER_RADIUS },
          ]}
        >
          <AppIcon name="lock" size={16} color={palette.warning} />
        </View>
        <View style={styles.headerText}>
          <Text numberOfLines={1} style={[styles.toolName, { color: palette.text }]}>
            {approval.toolName}
          </Text>
          {summaryText ? (
            <Text style={[styles.summary, { color: palette.textSecondary }]}>
              {summaryText}
            </Text>
          ) : null}
        </View>
      </View>

      {formattedArgs ? (
        <ScrollView
          nestedScrollEnabled
          style={[
            styles.argsBox,
            { backgroundColor: palette.fillSecondary, borderRadius: INNER_RADIUS },
          ]}
        >
          <Text selectable style={[styles.argsText, { color: palette.textSecondary }]}>
            {formattedArgs}
          </Text>
        </ScrollView>
      ) : null}

      <View style={styles.actions}>
        <JellyPressable
          disabled={busy !== null}
          onPress={() => void run('rejected')}
          style={[
            styles.actionBtn,
            {
              backgroundColor: palette.dangerSoft,
              borderRadius: INNER_RADIUS,
              opacity: busy !== null ? 0.5 : 1,
            },
          ]}
        >
          {busy === 'rejected' ? (
            <ActivityIndicator size="small" color={palette.danger} />
          ) : (
            <Text style={[styles.actionLabel, { color: palette.danger }]}>
              {t('common.reject')}
            </Text>
          )}
        </JellyPressable>

        <JellyPressable
          disabled={busy !== null}
          onPress={() => void run('approved')}
          style={[
            styles.actionBtn,
            {
              backgroundColor: palette.accentFill,
              borderRadius: INNER_RADIUS,
              opacity: busy !== null ? 0.5 : 1,
            },
          ]}
        >
          {busy === 'approved' ? (
            <ActivityIndicator size="small" color={palette.textInverse} />
          ) : (
            <Text style={[styles.actionLabel, { color: palette.textInverse }]}>
              {t('common.approve')}
            </Text>
          )}
        </JellyPressable>
      </View>
    </BentoCard>
  );
}

const styles = StyleSheet.create({
  card: {
    marginHorizontal: 14,
    marginVertical: 6,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    marginBottom: 10,
  },
  iconWrap: {
    width: 34,
    height: 34,
    alignItems: 'center',
    justifyContent: 'center',
  },
  headerText: {
    flex: 1,
    minWidth: 0,
  },
  toolName: {
    fontSize: 14,
    fontWeight: '700',
  },
  summary: {
    fontSize: 12.5,
    lineHeight: 17,
    marginTop: 2,
  },
  argsBox: {
    maxHeight: 120,
    padding: 10,
    marginBottom: 12,
  },
  argsText: {
    fontSize: 12,
    lineHeight: 17,
    fontFamily: Platform.select({ ios: 'Menlo', android: 'monospace', default: 'monospace' }),
  },
  actions: {
    flexDirection: 'row',
    gap: 10,
  },
  actionBtn: {
    flex: 1,
    minHeight: 42,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 12,
  },
  actionLabel: {
    fontSize: 14,
    fontWeight: '600',
  },
});
